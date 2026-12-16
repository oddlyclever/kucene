package com.oddlyclever.kucene

/**
 * Signed 128-bit integer arithmetic and binary representation for pure Kotlin Multiplatform code,
 * supporting [BigIntegerPoint] without JVM-only `BigInteger`.
 */
public data class Int128(
    /** Most-significant 64 bits (signed two's complement). */
    public val high: Long,
    /** Least-significant 64 bits (unsigned magnitude contribution). */
    public val low: Long,
) : Comparable<Int128> {
    override fun compareTo(other: Int128): Int {
        val hiCmp = high.compareTo(other.high)
        return if (hiCmp != 0) hiCmp else low.toULong().compareTo(other.low.toULong())
    }

    /** Encodes this value as 16 big-endian two's-complement bytes. */
    public fun toSignedBytes(): ByteArray = ByteArray(16).also { out ->
        for (i in 0 until 8) {
            out[i] = (high ushr (56 - 8 * i)).toByte()
            out[8 + i] = (low ushr (56 - 8 * i)).toByte()
        }
    }

    override fun toString(): String {
        if (this == MIN_VALUE) return MIN_DECIMAL
        if (this == ZERO) return "0"
        val negative = high < 0L
        val uHigh: ULong
        val uLow: ULong
        if (negative) {
            uLow = low.inv().toULong() + 1uL
            val carry = if (uLow == 0uL) 1uL else 0uL
            uHigh = high.inv().toULong() + carry
        } else {
            uHigh = high.toULong()
            uLow = low.toULong()
        }
        val limbs = ulongArrayOf(
            uHigh shr 32,
            uHigh and 0xFFFF_FFFFuL,
            uLow shr 32,
            uLow and 0xFFFF_FFFFuL,
        )
        val digits = StringBuilder(40)
        while (limbs[0] != 0uL || limbs[1] != 0uL || limbs[2] != 0uL || limbs[3] != 0uL) {
            var rem = 0uL
            for (i in 0 until 4) {
                val cur = (rem shl 32) or limbs[i]
                limbs[i] = cur / 10uL
                rem = cur % 10uL
            }
            digits.append(('0'.code + rem.toInt()).toChar())
        }
        if (negative) digits.append('-')
        return digits.reverse().toString()
    }

    public companion object {
        private const val MIN_DECIMAL: String = "-170141183460469231731687303715884105728"

        /** Smallest representable signed 128-bit integer (`-2^127`). */
        public val MIN_VALUE: Int128 = Int128(Long.MIN_VALUE, 0L)

        /** Largest representable signed 128-bit integer (`2^127 - 1`). */
        public val MAX_VALUE: Int128 = Int128(Long.MAX_VALUE, -1L)

        /** Zero (`0`). */
        public val ZERO: Int128 = Int128(0L, 0L)

        /** One (`1`). */
        public val ONE: Int128 = Int128(0L, 1L)

        /** Sign-extends a 64-bit [value] into an [Int128]. */
        public fun fromLong(value: Long): Int128 =
            Int128(if (value < 0L) -1L else 0L, value)

        /** Decodes a big-endian signed two's-complement byte array of 1..16 bytes into an [Int128]. */
        public fun fromSignedBytes(bytes: ByteArray): Int128 {
            require(bytes.size in 1..16) { "Expected 1..16 bytes, got ${bytes.size}" }
            val pad = if ((bytes[0].toInt() and 0x80) != 0) 0xFF.toByte() else 0
            val full = ByteArray(16) { pad }
            bytes.copyInto(full, destinationOffset = 16 - bytes.size)
            var h = 0L
            var l = 0L
            for (i in 0 until 8) {
                h = (h shl 8) or (full[i].toLong() and 0xFFL)
                l = (l shl 8) or (full[8 + i].toLong() and 0xFFL)
            }
            return Int128(h, l)
        }

        /** Parses a base-10 signed integer string in `[MIN_VALUE, MAX_VALUE]`. */
        public fun parse(decimal: String): Int128 {
            val s = decimal.trim()
            require(s.isNotEmpty()) { "Empty Int128 string" }
            var idx = 0
            var negative = false
            when (s[0]) {
                '-' -> {
                    negative = true
                    idx = 1
                }
                '+' -> idx = 1
            }
            require(idx < s.length) { "Invalid Int128 string: '$decimal'" }
            val limbs = ULongArray(4)
            for (i in idx until s.length) {
                val ch = s[i]
                require(ch in '0'..'9') { "Invalid Int128 string: '$decimal'" }
                var carry = (ch - '0').toULong()
                for (j in 3 downTo 0) {
                    val prod = limbs[j] * 10uL + carry
                    limbs[j] = prod and 0xFFFF_FFFFuL
                    carry = prod shr 32
                }
                require(carry == 0uL) { "Int128 overflow: '$decimal'" }
            }
            val uHigh = (limbs[0] shl 32) or limbs[1]
            val uLow = (limbs[2] shl 32) or limbs[3]
            if (!negative) {
                require(uHigh <= 0x7FFF_FFFF_FFFF_FFFFuL) { "Int128 overflow: '$decimal'" }
                return Int128(uHigh.toLong(), uLow.toLong())
            }
            if (uHigh == 0x8000_0000_0000_0000uL && uLow == 0uL) return MIN_VALUE
            require(uHigh < 0x8000_0000_0000_0000uL) { "Int128 overflow: '$decimal'" }
            val nLow = uLow.inv() + 1uL
            val carry = if (nLow == 0uL) 1uL else 0uL
            val nHigh = uHigh.inv() + carry
            return Int128(nHigh.toLong(), nLow.toLong())
        }
    }
}

/**
 * Helpers for indexing and querying N-dimensional binary point fields matching Apache Lucene's
 * `org.apache.lucene.document.BinaryPoint`.
 */
public object BinaryPoint {
    /** Concatenates 1 or more equal-length non-empty dimension byte arrays into a single packed point. */
    public fun pack(vararg point: ByteArray): ByteArray {
        require(point.isNotEmpty()) { "point must not be 0 dimensions" }
        val bytesPerDim = point[0].size
        require(bytesPerDim > 0) { "point must not have 0-length values" }
        for (i in 1 until point.size) {
            require(point[i].size == bytesPerDim) {
                "all dimensions must have same bytes length; got $bytesPerDim and ${point[i].size}"
            }
        }
        val packed = ByteArray(point.size * bytesPerDim)
        for (i in point.indices) {
            point[i].copyInto(packed, destinationOffset = i * bytesPerDim)
        }
        return packed
    }

    /** Creates an indexed [PackedPointField] containing an N-dimensional binary point. */
    public fun field(name: String, vararg point: ByteArray): PackedPointField {
        val packed = pack(*point)
        return PackedPointField(name, packed, point[0].size)
    }

    /** Creates a 1D exact-match point query matching [value]. */
    public fun newExactQuery(field: String, value: ByteArray): Query =
        newRangeQuery(field, value, value)

    /** Creates a 1D inclusive binary range query on `[lowerValue, upperValue]` in unsigned byte order. */
    public fun newRangeQuery(field: String, lowerValue: ByteArray, upperValue: ByteArray): Query =
        newRangeQuery(field, arrayOf(lowerValue), arrayOf(upperValue))

    /** Creates an N-dimensional inclusive binary range query in unsigned byte order. */
    public fun newRangeQuery(
        field: String,
        lowerValues: Array<ByteArray>,
        upperValues: Array<ByteArray>,
    ): Query {
        require(lowerValues.size == upperValues.size) {
            "lowerValues and upperValues must have the same number of dimensions"
        }
        require(lowerValues.isNotEmpty()) { "point range must have at least 1 dimension" }
        val lo = pack(*lowerValues)
        val hi = pack(*upperValues)
        val numDims = lowerValues.size
        val bytesPerDim = lowerValues[0].size
        require(upperValues[0].size == bytesPerDim) {
            "lower and upper dimensions must have the same byte length; got $bytesPerDim and ${upperValues[0].size}"
        }
        return PointPredicateQuery(field, "BinaryPointRange($numDims dims, $bytesPerDim bytes)") { packed ->
            if (packed.size != lo.size) return@PointPredicateQuery false
            for (d in 0 until numDims) {
                val off = d * bytesPerDim
                if (compareUnsignedSlice(packed, off, lo, off, bytesPerDim) < 0) return@PointPredicateQuery false
                if (compareUnsignedSlice(packed, off, hi, off, bytesPerDim) > 0) return@PointPredicateQuery false
            }
            true
        }
    }

    /** Creates a 1D set query matching any of [values]. */
    public fun newSetQuery(field: String, vararg values: ByteArray): Query =
        newSetQuery(field, values.toList())

    /** Creates a 1D set query matching any of [values]. Returns [MatchNoDocsQuery] when empty. */
    public fun newSetQuery(field: String, values: Collection<ByteArray>): Query {
        if (values.isEmpty()) return MatchNoDocsQuery
        val iterator = values.iterator()
        val bytesPerDim = iterator.next().size
        require(bytesPerDim > 0) { "BinaryPoint values must not be empty" }
        for (v in values) {
            require(v.size == bytesPerDim) {
                "all byte[] must be the same length, but saw $bytesPerDim and ${v.size}"
            }
        }
        return PointInSetQuery(field, values.map { it.copyOf() }, bytesPerDim)
    }

    internal fun compareUnsignedSlice(a: ByteArray, aOff: Int, b: ByteArray, bOff: Int, len: Int): Int {
        for (i in 0 until len) {
            val av = a[aOff + i].toInt() and 0xFF
            val bv = b[bOff + i].toInt() and 0xFF
            if (av != bv) return av - bv
        }
        return 0
    }
}

/**
 * Helpers for indexing and querying 128-bit signed integer points (`BigInteger` parity via pure-KMP
 * [Int128]), matching Apache Lucene's sandbox `org.apache.lucene.sandbox.document.BigIntegerPoint`.
 */
public object BigIntegerPoint {
    /** Number of bytes per dimension (`16` bytes / 128 bits). */
    public const val BYTES: Int = 16

    /** Minimum representable 128-bit signed integer (`-2^127`). */
    public val MIN_VALUE: Int128 = Int128.MIN_VALUE

    /** Maximum representable 128-bit signed integer (`2^127 - 1`). */
    public val MAX_VALUE: Int128 = Int128.MAX_VALUE

    /** Encodes a single [Int128] dimension as 16 sortable big-endian bytes into [dest] at [offset]. */
    public fun encodeDimension(value: Int128, dest: ByteArray, offset: Int = 0) {
        val sortableHigh = value.high xor Long.MIN_VALUE
        for (i in 0 until 8) {
            dest[offset + i] = (sortableHigh ushr (56 - 8 * i)).toByte()
            dest[offset + 8 + i] = (value.low ushr (56 - 8 * i)).toByte()
        }
    }

    /** Encodes one [Int128] into a fresh 16-byte sortable array. */
    public fun encode(value: Int128): ByteArray = ByteArray(BYTES).also { encodeDimension(value, it, 0) }

    /** Encodes a base-10 integer string into a fresh 16-byte sortable array. */
    public fun encode(decimal: String): ByteArray = encode(Int128.parse(decimal))

    /** Decodes 16 sortable bytes from [encoded] starting at [offset] back into an [Int128]. */
    public fun decodeDimension(encoded: ByteArray, offset: Int = 0): Int128 {
        var rawHigh = 0L
        var low = 0L
        for (i in 0 until 8) {
            rawHigh = (rawHigh shl 8) or (encoded[offset + i].toLong() and 0xFFL)
            low = (low shl 8) or (encoded[offset + 8 + i].toLong() and 0xFFL)
        }
        return Int128(rawHigh xor Long.MIN_VALUE, low)
    }

    /** Packs N-dimensional [Int128] values into `point.size * 16` sortable bytes. */
    public fun pack(vararg point: Int128): ByteArray {
        require(point.isNotEmpty()) { "point must not be 0 dimensions" }
        val packed = ByteArray(point.size * BYTES)
        for (d in point.indices) encodeDimension(point[d], packed, d * BYTES)
        return packed
    }

    /** Creates an indexed [PackedPointField] for an N-dimensional [Int128] point. */
    public fun field(name: String, vararg point: Int128): PackedPointField =
        PackedPointField(name, pack(*point), BYTES)

    /** Creates an indexed [PackedPointField] for an N-dimensional base-10 point. */
    public fun field(name: String, vararg point: String): PackedPointField =
        field(name, *point.map { Int128.parse(it) }.toTypedArray())

    /** Creates a 1D exact-match query matching [value]. */
    public fun newExactQuery(field: String, value: Int128): Query =
        newRangeQuery(field, value, value)

    /** Creates a 1D exact-match query matching base-10 [value]. */
    public fun newExactQuery(field: String, value: String): Query =
        newExactQuery(field, Int128.parse(value))

    /** Creates a 1D inclusive range query on `[lowerValue, upperValue]`. */
    public fun newRangeQuery(field: String, lowerValue: Int128, upperValue: Int128): Query =
        newRangeQuery(field, arrayOf(lowerValue), arrayOf(upperValue))

    /** Creates a 1D inclusive range query on `[lowerValue, upperValue]` parsed from base-10 strings. */
    public fun newRangeQuery(field: String, lowerValue: String, upperValue: String): Query =
        newRangeQuery(field, Int128.parse(lowerValue), Int128.parse(upperValue))

    /** Creates an N-dimensional inclusive range query on `[lowerValues, upperValues]`. */
    public fun newRangeQuery(
        field: String,
        lowerValues: Array<Int128>,
        upperValues: Array<Int128>,
    ): Query {
        require(lowerValues.size == upperValues.size) {
            "lowerValues and upperValues must have the same number of dimensions"
        }
        return BinaryPoint.newRangeQuery(
            field,
            Array(lowerValues.size) { encode(lowerValues[it]) },
            Array(upperValues.size) { encode(upperValues[it]) },
        )
    }

    /** Creates a 1D set query matching any of [values]. */
    public fun newSetQuery(field: String, vararg values: Int128): Query =
        newSetQuery(field, values.toList())

    /** Creates a 1D set query matching any of [values]. Returns [MatchNoDocsQuery] when empty. */
    public fun newSetQuery(field: String, values: Collection<Int128>): Query =
        BinaryPoint.newSetQuery(field, values.map { encode(it) })

    /** Creates a 1D set query matching any of the base-10 [values]. */
    public fun newSetQuery(field: String, vararg values: String): Query =
        newSetQuery(field, values.map { Int128.parse(it) })
}

/**
 * Helpers for indexing and querying exact keyword values backed by both an inverted index
 * ([StringField]) and sorted doc values ([SortedDocValuesField]), matching Apache Lucene's
 * `org.apache.lucene.document.KeywordField`.
 *
 * Pure KMP factory objects (`KeywordField`, `IntPoint`, `LongPoint`, `FloatPoint`, `DoublePoint`,
 * `IntField`, `LongField`, `FloatField`, `DoubleField`) emit immutable [Field]s and therefore
 * omit Lucene Java's mutable `set*Value` / `numericValue` / `binaryValue` / `storedValue` methods.
 */
public object KeywordField {
    /**
     * Returns the pair of fields needed to index [value] into [name] for exact queries and sorting
     * (storing the raw value when [stored] is `true`).
     */
    public fun fields(name: String, value: String, stored: Boolean = false): List<Field> =
        listOf(StringField(name, value, stored), SortedDocValuesField(name, value))

    /** Creates an exact-match constant-score query for [value] in [field]. */
    public fun newExactQuery(field: String, value: String): Query =
        ConstantScoreQuery(TermQuery(field, value))

    /** Creates a set query matching any of [values] in [field]. */
    public fun newSetQuery(field: String, vararg values: String): Query =
        newSetQuery(field, values.toList())

    /**
     * Creates an [IndexOrDocValuesQuery] over [TermInSetQuery] and [SortedDocValuesSetQuery],
     * matching Lucene's `KeywordField.newSetQuery`.
     */
    public fun newSetQuery(field: String, values: Collection<String>): Query =
        IndexOrDocValuesQuery(
            indexQuery = TermInSetQuery(field, values.toSet()),
            dvQuery = SortedDocValuesSetQuery(field, values),
        )

    /** Creates a [SortField.SortedSet] for [field], matching `KeywordField.newSortField`. */
    public fun newSortField(
        field: String,
        reverse: Boolean = false,
        selector: SortedSetSelector = SortedSetSelector.Min,
        missingLast: Boolean = false,
    ): SortField = SortField.SortedSet(field, reverse, selector, missingLast)
}

/**
 * Helpers for indexing and querying N-dimensional 32-bit signed integer points, matching Apache
 * Lucene's `org.apache.lucene.document.IntPoint`.
 */
public object IntPoint {
    /** Number of bytes per encoded integer dimension (`4` bytes / 32 bits). */
    public const val BYTES: Int = 4

    /** Encodes [value] into 4 big-endian sortable bytes inside [dest] at [offset]. */
    public fun encodeDimension(value: Int, dest: ByteArray, offset: Int = 0) {
        val sortable = value xor Int.MIN_VALUE
        for (i in 0 until BYTES) {
            dest[offset + i] = (sortable ushr (24 - 8 * i)).toByte()
        }
    }

    /** Encodes a single [value] into a fresh 4-byte sortable array. */
    public fun encode(value: Int): ByteArray = ByteArray(BYTES).also { encodeDimension(value, it, 0) }

    /** Decodes 4 sortable bytes from [encoded] starting at [offset] back into an `Int`. */
    public fun decodeDimension(encoded: ByteArray, offset: Int = 0): Int {
        var raw = 0
        for (i in 0 until BYTES) {
            raw = (raw shl 8) or (encoded[offset + i].toInt() and 0xFF)
        }
        return raw xor Int.MIN_VALUE
    }

    /** Packs N-dimensional integer coordinates into `point.size * 4` sortable bytes. */
    public fun pack(vararg point: Int): ByteArray {
        require(point.isNotEmpty()) { "point must not be 0 dimensions" }
        val packed = ByteArray(point.size * BYTES)
        for (d in point.indices) encodeDimension(point[d], packed, d * BYTES)
        return packed
    }

    /** Creates an indexed [PackedPointField] for an N-dimensional integer point. */
    public fun field(name: String, vararg point: Int): PackedPointField =
        PackedPointField(name, pack(*point), BYTES)

    /** Creates a 1D exact-match query matching [value]. */
    public fun newExactQuery(field: String, value: Int): Query = newRangeQuery(field, value, value)

    /** Creates a 1D inclusive range query on `[lowerValue, upperValue]`. */
    public fun newRangeQuery(field: String, lowerValue: Int, upperValue: Int): Query =
        newRangeQuery(field, intArrayOf(lowerValue), intArrayOf(upperValue))

    /** Creates an N-dimensional inclusive range query on `[lowerValues, upperValues]`. */
    public fun newRangeQuery(field: String, lowerValues: IntArray, upperValues: IntArray): Query {
        require(lowerValues.size == upperValues.size) {
            "lowerValues and upperValues must have the same number of dimensions"
        }
        return BinaryPoint.newRangeQuery(
            field,
            Array(lowerValues.size) { encode(lowerValues[it]) },
            Array(upperValues.size) { encode(upperValues[it]) },
        )
    }

    /** Creates a 1D set query matching any of [values]. */
    public fun newSetQuery(field: String, vararg values: Int): Query = newSetQuery(field, values.toList())

    /** Creates a 1D set query matching any of [values]. Returns [MatchNoDocsQuery] when empty. */
    public fun newSetQuery(field: String, values: Collection<Int>): Query =
        BinaryPoint.newSetQuery(field, values.map { encode(it) })
}

/**
 * Helpers for indexing and querying N-dimensional 32-bit IEEE-754 float points, matching Apache
 * Lucene's `org.apache.lucene.document.FloatPoint`.
 */
public object FloatPoint {
    /** Number of bytes per encoded float dimension (`4` bytes / 32 bits). */
    public const val BYTES: Int = 4

    internal fun sortableFloatInt(f: Float): Int =
        f.toBits().let { it xor ((it shr 31) and 0x7FFFFFFF) }

    internal fun fromSortableFloatInt(encoded: Int): Float =
        Float.fromBits(encoded xor ((encoded shr 31) and 0x7FFFFFFF))

    /** Returns the least float strictly greater than [f] per total float order (`+0f` for `-0f`). */
    public fun nextUp(f: Float): Float {
        if (f.isNaN() || f == Float.POSITIVE_INFINITY) return f
        val bits = f.toRawBits()
        if (bits == Int.MIN_VALUE) return +0.0f
        return Float.fromBits(if (f >= 0.0f) bits + 1 else bits - 1)
    }

    /** Returns the greatest float strictly less than [f] per total float order (`-0f` for `+0f`). */
    public fun nextDown(f: Float): Float {
        if (f.isNaN() || f == Float.NEGATIVE_INFINITY) return f
        val bits = f.toRawBits()
        if (bits == 0) return -0.0f
        if (bits == Int.MIN_VALUE) return Float.fromBits(Int.MIN_VALUE + 1)
        return Float.fromBits(if (f > 0.0f) bits - 1 else bits + 1)
    }

    /** Encodes [value] into 4 sortable big-endian bytes inside [dest] at [offset]. */
    public fun encodeDimension(value: Float, dest: ByteArray, offset: Int = 0): Unit =
        IntPoint.encodeDimension(sortableFloatInt(value), dest, offset)

    /** Encodes a single [value] into a fresh 4-byte sortable array. */
    public fun encode(value: Float): ByteArray = ByteArray(BYTES).also { encodeDimension(value, it, 0) }

    /** Decodes 4 sortable bytes from [encoded] starting at [offset] back into a `Float`. */
    public fun decodeDimension(encoded: ByteArray, offset: Int = 0): Float =
        fromSortableFloatInt(IntPoint.decodeDimension(encoded, offset))

    /** Packs N-dimensional float coordinates into `point.size * 4` sortable bytes. */
    public fun pack(vararg point: Float): ByteArray {
        require(point.isNotEmpty()) { "point must not be 0 dimensions" }
        val packed = ByteArray(point.size * BYTES)
        for (d in point.indices) encodeDimension(point[d], packed, d * BYTES)
        return packed
    }

    /** Creates an indexed [PackedPointField] for an N-dimensional float point. */
    public fun field(name: String, vararg point: Float): PackedPointField =
        PackedPointField(name, pack(*point), BYTES)

    /** Creates a 1D exact-match query matching [value]. */
    public fun newExactQuery(field: String, value: Float): Query = newRangeQuery(field, value, value)

    /** Creates a 1D inclusive range query on `[lowerValue, upperValue]`. */
    public fun newRangeQuery(field: String, lowerValue: Float, upperValue: Float): Query =
        newRangeQuery(field, floatArrayOf(lowerValue), floatArrayOf(upperValue))

    /** Creates an N-dimensional inclusive range query on `[lowerValues, upperValues]`. */
    public fun newRangeQuery(field: String, lowerValues: FloatArray, upperValues: FloatArray): Query {
        require(lowerValues.size == upperValues.size) {
            "lowerValues and upperValues must have the same number of dimensions"
        }
        return BinaryPoint.newRangeQuery(
            field,
            Array(lowerValues.size) { encode(lowerValues[it]) },
            Array(upperValues.size) { encode(upperValues[it]) },
        )
    }

    /** Creates a 1D set query matching any of [values]. */
    public fun newSetQuery(field: String, vararg values: Float): Query = newSetQuery(field, values.toList())

    /** Creates a 1D set query matching any of [values]. Returns [MatchNoDocsQuery] when empty. */
    public fun newSetQuery(field: String, values: Collection<Float>): Query =
        BinaryPoint.newSetQuery(field, values.map { encode(it) })
}

/**
 * Builder combining multiple N-dimensional integer ranges into a single disjunctive query over
 * [field], matching Apache Lucene's sandbox `IntPointMultiRangeBuilder`.
 */
public class IntPointMultiRangeBuilder(
    /** Indexed point field name. */
    public val field: String,
    /** Fixed point dimensionality (must be at least `1`). */
    public val numDims: Int,
) {
    init {
        require(numDims >= 1) { "numDims must be >= 1, got $numDims" }
    }

    private val clauses: ArrayList<Pair<ByteArray, ByteArray>> = ArrayList()

    /** Adds a 1D inclusive range `[lowerValue, upperValue]` (requires [numDims] == `1`). */
    public fun add(lowerValue: Int, upperValue: Int) {
        require(numDims == 1) { "1D add requires numDims == 1, got $numDims" }
        add(intArrayOf(lowerValue), intArrayOf(upperValue))
    }

    /** Adds an N-dimensional inclusive range `[lowerValues, upperValues]`. */
    public fun add(lowerValues: IntArray, upperValues: IntArray) {
        require(lowerValues.size == numDims && upperValues.size == numDims) {
            "Passed in range does not conform to specified dimensions ($numDims)"
        }
        for (d in 0 until numDims) {
            require(upperValues[d] >= lowerValues[d]) {
                "Upper value of range (${upperValues[d]}) should be greater than or equal to lower value (${lowerValues[d]})"
            }
        }
        clauses.add(IntPoint.pack(*lowerValues) to IntPoint.pack(*upperValues))
    }

    /** Builds the disjunctive point range query, returning [MatchNoDocsQuery] when empty. */
    public fun build(): Query {
        if (clauses.isEmpty()) return MatchNoDocsQuery
        val snapshot = clauses.toList()
        val dims = numDims
        val bpd = IntPoint.BYTES
        val expectedLen = dims * bpd
        return PointPredicateQuery(field, "IntPointMultiRange($dims dims, ${snapshot.size} ranges)") { packed ->
            if (packed.size != expectedLen) return@PointPredicateQuery false
            snapshot.any { (lo, hi) ->
                var match = true
                for (d in 0 until dims) {
                    val off = d * bpd
                    if (BinaryPoint.compareUnsignedSlice(packed, off, lo, off, bpd) < 0 ||
                        BinaryPoint.compareUnsignedSlice(packed, off, hi, off, bpd) > 0
                    ) {
                        match = false
                        break
                    }
                }
                match
            }
        }
    }
}

/**
 * Builder combining multiple N-dimensional float ranges into a single disjunctive query over [field],
 * matching Apache Lucene's sandbox `FloatPointMultiRangeBuilder`.
 */
public class FloatPointMultiRangeBuilder(
    /** Indexed point field name. */
    public val field: String,
    /** Fixed point dimensionality (must be at least `1`). */
    public val numDims: Int,
) {
    init {
        require(numDims >= 1) { "numDims must be >= 1, got $numDims" }
    }

    private val clauses: ArrayList<Pair<ByteArray, ByteArray>> = ArrayList()

    /** Adds a 1D inclusive range `[lowerValue, upperValue]` (requires [numDims] == `1`). */
    public fun add(lowerValue: Float, upperValue: Float) {
        require(numDims == 1) { "1D add requires numDims == 1, got $numDims" }
        add(floatArrayOf(lowerValue), floatArrayOf(upperValue))
    }

    /** Adds an N-dimensional inclusive range `[lowerValues, upperValues]`. */
    public fun add(lowerValues: FloatArray, upperValues: FloatArray) {
        require(lowerValues.size == numDims && upperValues.size == numDims) {
            "Passed in range does not conform to specified dimensions ($numDims)"
        }
        for (d in 0 until numDims) {
            require(lowerValues[d].compareTo(upperValues[d]) <= 0) {
                "Upper value of range (${upperValues[d]}) should be greater than or equal to lower value (${lowerValues[d]})"
            }
        }
        clauses.add(FloatPoint.pack(*lowerValues) to FloatPoint.pack(*upperValues))
    }

    /** Builds the disjunctive point range query, returning [MatchNoDocsQuery] when empty. */
    public fun build(): Query {
        if (clauses.isEmpty()) return MatchNoDocsQuery
        val snapshot = clauses.toList()
        val dims = numDims
        val bpd = FloatPoint.BYTES
        val expectedLen = dims * bpd
        return PointPredicateQuery(field, "FloatPointMultiRange($dims dims, ${snapshot.size} ranges)") { packed ->
            if (packed.size != expectedLen) return@PointPredicateQuery false
            snapshot.any { (lo, hi) ->
                var match = true
                for (d in 0 until dims) {
                    val off = d * bpd
                    if (BinaryPoint.compareUnsignedSlice(packed, off, lo, off, bpd) < 0 ||
                        BinaryPoint.compareUnsignedSlice(packed, off, hi, off, bpd) > 0
                    ) {
                        match = false
                        break
                    }
                }
                match
            }
        }
    }
}

/**
 * Helpers for indexing and querying N-dimensional 64-bit signed integer points, matching Apache
 * Lucene's `org.apache.lucene.document.LongPoint`.
 */
public object LongPoint {
    /** Number of bytes per encoded long dimension (`8` bytes / 64 bits). */
    public const val BYTES: Int = 8

    /** Encodes [value] into 8 big-endian sortable bytes inside [dest] at [offset]. */
    public fun encodeDimension(value: Long, dest: ByteArray, offset: Int = 0) {
        val sortable = value xor Long.MIN_VALUE
        for (i in 0 until BYTES) {
            dest[offset + i] = (sortable ushr (56 - 8 * i)).toByte()
        }
    }

    /** Encodes a single [value] into a fresh 8-byte sortable array. */
    public fun encode(value: Long): ByteArray = ByteArray(BYTES).also { encodeDimension(value, it, 0) }

    /** Decodes 8 sortable bytes from [encoded] starting at [offset] back into a `Long`. */
    public fun decodeDimension(encoded: ByteArray, offset: Int = 0): Long {
        var raw = 0L
        for (i in 0 until BYTES) {
            raw = (raw shl 8) or (encoded[offset + i].toLong() and 0xFFL)
        }
        return raw xor Long.MIN_VALUE
    }

    /** Packs N-dimensional long coordinates into `point.size * 8` sortable bytes. */
    public fun pack(vararg point: Long): ByteArray {
        require(point.isNotEmpty()) { "point must not be 0 dimensions" }
        val packed = ByteArray(point.size * BYTES)
        for (d in point.indices) encodeDimension(point[d], packed, d * BYTES)
        return packed
    }

    /** Unpacks `buf.size` dimensions starting at [start] from [packed] into [buf]. */
    public fun unpack(packed: ByteArray, start: Int, buf: LongArray) {
        for (i in buf.indices) {
            buf[i] = decodeDimension(packed, start + i * BYTES)
        }
    }

    /** Creates an indexed [PackedPointField] for an N-dimensional long point. */
    public fun field(name: String, vararg point: Long): PackedPointField =
        PackedPointField(name, pack(*point), BYTES)

    /** Creates a 1D exact-match query matching [value]. */
    public fun newExactQuery(field: String, value: Long): Query = newRangeQuery(field, value, value)

    /** Creates a 1D inclusive range query on `[lowerValue, upperValue]`. */
    public fun newRangeQuery(field: String, lowerValue: Long, upperValue: Long): Query =
        newRangeQuery(field, longArrayOf(lowerValue), longArrayOf(upperValue))

    /** Creates an N-dimensional inclusive range query on `[lowerValues, upperValues]`. */
    public fun newRangeQuery(field: String, lowerValues: LongArray, upperValues: LongArray): Query {
        require(lowerValues.size == upperValues.size) {
            "lowerValues and upperValues must have the same number of dimensions"
        }
        return BinaryPoint.newRangeQuery(
            field,
            Array(lowerValues.size) { encode(lowerValues[it]) },
            Array(upperValues.size) { encode(upperValues[it]) },
        )
    }

    /** Creates a 1D set query matching any of [values]. */
    public fun newSetQuery(field: String, vararg values: Long): Query = newSetQuery(field, values.toList())

    /** Creates a 1D set query matching any of [values]. Returns [MatchNoDocsQuery] when empty. */
    public fun newSetQuery(field: String, values: Collection<Long>): Query =
        BinaryPoint.newSetQuery(field, values.map { encode(it) })
}

/**
 * Helpers for indexing and querying N-dimensional 64-bit IEEE-754 double points, matching Apache
 * Lucene's `org.apache.lucene.document.DoublePoint`.
 */
public object DoublePoint {
    /** Number of bytes per encoded double dimension (`8` bytes / 64 bits). */
    public const val BYTES: Int = 8

    internal fun sortableDoubleLong(d: Double): Long =
        d.toBits().let { it xor ((it shr 63) and 0x7FFF_FFFF_FFFF_FFFFL) }

    internal fun fromSortableDoubleLong(encoded: Long): Double =
        Double.fromBits(encoded xor ((encoded shr 63) and 0x7FFF_FFFF_FFFF_FFFFL))

    /** Returns the least double strictly greater than [d] per total double order (`+0.0` for `-0.0`). */
    public fun nextUp(d: Double): Double {
        if (d.isNaN() || d == Double.POSITIVE_INFINITY) return d
        val bits = d.toRawBits()
        if (bits == Long.MIN_VALUE) return +0.0
        return Double.fromBits(if (d >= 0.0) bits + 1L else bits - 1L)
    }

    /** Returns the greatest double strictly less than [d] per total double order (`-0.0` for `+0.0`). */
    public fun nextDown(d: Double): Double {
        if (d.isNaN() || d == Double.NEGATIVE_INFINITY) return d
        val bits = d.toRawBits()
        if (bits == 0L) return -0.0
        if (bits == Long.MIN_VALUE) return Double.fromBits(Long.MIN_VALUE + 1L)
        return Double.fromBits(if (d > 0.0) bits - 1L else bits + 1L)
    }

    /** Encodes [value] into 8 sortable big-endian bytes inside [dest] at [offset]. */
    public fun encodeDimension(value: Double, dest: ByteArray, offset: Int = 0): Unit =
        LongPoint.encodeDimension(sortableDoubleLong(value), dest, offset)

    /** Encodes a single [value] into a fresh 8-byte sortable array. */
    public fun encode(value: Double): ByteArray = ByteArray(BYTES).also { encodeDimension(value, it, 0) }

    /** Decodes 8 sortable bytes from [encoded] starting at [offset] back into a `Double`. */
    public fun decodeDimension(encoded: ByteArray, offset: Int = 0): Double =
        fromSortableDoubleLong(LongPoint.decodeDimension(encoded, offset))

    /** Packs N-dimensional double coordinates into `point.size * 8` sortable bytes. */
    public fun pack(vararg point: Double): ByteArray {
        require(point.isNotEmpty()) { "point must not be 0 dimensions" }
        val packed = ByteArray(point.size * BYTES)
        for (d in point.indices) encodeDimension(point[d], packed, d * BYTES)
        return packed
    }

    /** Unpacks `buf.size` dimensions starting at [start] from [packed] into [buf]. */
    public fun unpack(packed: ByteArray, start: Int, buf: DoubleArray) {
        for (i in buf.indices) {
            buf[i] = decodeDimension(packed, start + i * BYTES)
        }
    }

    /** Creates an indexed [PackedPointField] for an N-dimensional double point. */
    public fun field(name: String, vararg point: Double): PackedPointField =
        PackedPointField(name, pack(*point), BYTES)

    /** Creates a 1D exact-match query matching [value]. */
    public fun newExactQuery(field: String, value: Double): Query = newRangeQuery(field, value, value)

    /** Creates a 1D inclusive range query on `[lowerValue, upperValue]`. */
    public fun newRangeQuery(field: String, lowerValue: Double, upperValue: Double): Query =
        newRangeQuery(field, doubleArrayOf(lowerValue), doubleArrayOf(upperValue))

    /** Creates an N-dimensional inclusive range query on `[lowerValues, upperValues]`. */
    public fun newRangeQuery(field: String, lowerValues: DoubleArray, upperValues: DoubleArray): Query {
        require(lowerValues.size == upperValues.size) {
            "lowerValues and upperValues must have the same number of dimensions"
        }
        return BinaryPoint.newRangeQuery(
            field,
            Array(lowerValues.size) { encode(lowerValues[it]) },
            Array(upperValues.size) { encode(upperValues[it]) },
        )
    }

    /** Creates a 1D set query matching any of [values]. */
    public fun newSetQuery(field: String, vararg values: Double): Query = newSetQuery(field, values.toList())

    /** Creates a 1D set query matching any of [values]. Returns [MatchNoDocsQuery] when empty. */
    public fun newSetQuery(field: String, values: Collection<Double>): Query =
        BinaryPoint.newSetQuery(field, values.map { encode(it) })
}

/**
 * Builder combining multiple N-dimensional long ranges into a single disjunctive query over
 * [field], matching Apache Lucene's sandbox `LongPointMultiRangeBuilder`.
 */
public class LongPointMultiRangeBuilder(
    /** Indexed point field name. */
    public val field: String,
    /** Fixed point dimensionality (must be at least `1`). */
    public val numDims: Int,
) {
    init {
        require(numDims >= 1) { "numDims must be >= 1, got $numDims" }
    }

    private val clauses: ArrayList<Pair<ByteArray, ByteArray>> = ArrayList()

    /** Adds a 1D inclusive range `[lowerValue, upperValue]` (requires [numDims] == `1`). */
    public fun add(lowerValue: Long, upperValue: Long) {
        require(numDims == 1) { "1D add requires numDims == 1, got $numDims" }
        add(longArrayOf(lowerValue), longArrayOf(upperValue))
    }

    /** Adds an N-dimensional inclusive range `[lowerValues, upperValues]`. */
    public fun add(lowerValues: LongArray, upperValues: LongArray) {
        require(lowerValues.size == numDims && upperValues.size == numDims) {
            "Passed in range does not conform to specified dimensions ($numDims)"
        }
        for (d in 0 until numDims) {
            require(upperValues[d] >= lowerValues[d]) {
                "Upper value of range (${upperValues[d]}) should be greater than or equal to lower value (${lowerValues[d]})"
            }
        }
        clauses.add(LongPoint.pack(*lowerValues) to LongPoint.pack(*upperValues))
    }

    /** Builds the disjunctive point range query, returning [MatchNoDocsQuery] when empty. */
    public fun build(): Query {
        if (clauses.isEmpty()) return MatchNoDocsQuery
        val snapshot = clauses.toList()
        val dims = numDims
        val bpd = LongPoint.BYTES
        val expectedLen = dims * bpd
        return PointPredicateQuery(field, "LongPointMultiRange($dims dims, ${snapshot.size} ranges)") { packed ->
            if (packed.size != expectedLen) return@PointPredicateQuery false
            snapshot.any { (lo, hi) ->
                var match = true
                for (d in 0 until dims) {
                    val off = d * bpd
                    if (BinaryPoint.compareUnsignedSlice(packed, off, lo, off, bpd) < 0 ||
                        BinaryPoint.compareUnsignedSlice(packed, off, hi, off, bpd) > 0
                    ) {
                        match = false
                        break
                    }
                }
                match
            }
        }
    }
}

/**
 * Builder combining multiple N-dimensional double ranges into a single disjunctive query over
 * [field], matching Apache Lucene's sandbox `DoublePointMultiRangeBuilder`.
 */
public class DoublePointMultiRangeBuilder(
    /** Indexed point field name. */
    public val field: String,
    /** Fixed point dimensionality (must be at least `1`). */
    public val numDims: Int,
) {
    init {
        require(numDims >= 1) { "numDims must be >= 1, got $numDims" }
    }

    private val clauses: ArrayList<Pair<ByteArray, ByteArray>> = ArrayList()

    /** Adds a 1D inclusive range `[lowerValue, upperValue]` (requires [numDims] == `1`). */
    public fun add(lowerValue: Double, upperValue: Double) {
        require(numDims == 1) { "1D add requires numDims == 1, got $numDims" }
        add(doubleArrayOf(lowerValue), doubleArrayOf(upperValue))
    }

    /** Adds an N-dimensional inclusive range `[lowerValues, upperValues]`. */
    public fun add(lowerValues: DoubleArray, upperValues: DoubleArray) {
        require(lowerValues.size == numDims && upperValues.size == numDims) {
            "Passed in range does not conform to specified dimensions ($numDims)"
        }
        for (d in 0 until numDims) {
            require(lowerValues[d].compareTo(upperValues[d]) <= 0) {
                "Upper value of range (${upperValues[d]}) should be greater than or equal to lower value (${lowerValues[d]})"
            }
        }
        clauses.add(DoublePoint.pack(*lowerValues) to DoublePoint.pack(*upperValues))
    }

    /** Builds the disjunctive point range query, returning [MatchNoDocsQuery] when empty. */
    public fun build(): Query {
        if (clauses.isEmpty()) return MatchNoDocsQuery
        val snapshot = clauses.toList()
        val dims = numDims
        val bpd = DoublePoint.BYTES
        val expectedLen = dims * bpd
        return PointPredicateQuery(field, "DoublePointMultiRange($dims dims, ${snapshot.size} ranges)") { packed ->
            if (packed.size != expectedLen) return@PointPredicateQuery false
            snapshot.any { (lo, hi) ->
                var match = true
                for (d in 0 until dims) {
                    val off = d * bpd
                    if (BinaryPoint.compareUnsignedSlice(packed, off, lo, off, bpd) < 0 ||
                        BinaryPoint.compareUnsignedSlice(packed, off, hi, off, bpd) > 0
                    ) {
                        match = false
                        break
                    }
                }
                match
            }
        }
    }
}

/**
 * Unified 64-bit signed integer field helpers pairing a 1D point ([PackedPointField]) with sorted
 * numeric doc values ([SortedNumericDocValuesField]) and optional storage ([StoredField]),
 * matching Apache Lucene's `org.apache.lucene.document.LongField`.
 */
public object LongField {
    /**
     * Returns the fields needed to index [value] into [name] for fast point queries, doc-values
     * sorting/fallbacks, and optional stored retrieval.
     */
    public fun fields(name: String, value: Long, stored: Boolean = false): List<Field> = buildList {
        add(LongPoint.field(name, value))
        add(SortedNumericDocValuesField(name, value))
        if (stored) add(StoredField(name, value.toString()))
    }

    /** Creates an exact-match constant-score query for [value] in [field]. */
    public fun newExactQuery(field: String, value: Long): Query =
        newRangeQuery(field, value, value)

    /**
     * Creates a 1D inclusive range query over `[lowerValue, upperValue]`, matching Lucene's
     * `LongField.newRangeQuery`.
     */
    public fun newRangeQuery(field: String, lowerValue: Long, upperValue: Long): Query {
        val fallback = IndexOrDocValuesQuery(
            indexQuery = LongPoint.newRangeQuery(field, lowerValue, upperValue),
            dvQuery = DocValuesRangeQuery(field, lowerValue, upperValue),
        )
        return IndexSortSortedNumericDocValuesRangeQuery(field, lowerValue, upperValue, fallback)
    }

    /** Creates a set query matching any of [values] in [field]. */
    public fun newSetQuery(field: String, vararg values: Long): Query =
        newSetQuery(field, values.toList())

    /** Creates an [IndexOrDocValuesQuery] over [LongPoint.newSetQuery] and [SortedNumericDocValuesSetQuery]. */
    public fun newSetQuery(field: String, values: Collection<Long>): Query =
        IndexOrDocValuesQuery(
            indexQuery = LongPoint.newSetQuery(field, values),
            dvQuery = SortedNumericDocValuesSetQuery(field, values),
        )

    /** Creates a [SortField.SortedNumeric] for `Long` values in [field], matching `LongField.newSortField`. */
    public fun newSortField(
        field: String,
        reverse: Boolean = false,
        selector: SortedNumericSelector = SortedNumericSelector.Min,
        missingValue: Long? = null,
    ): SortField = SortField.SortedNumeric(field, NumericSortType.Long, reverse, selector, missingValue?.toDouble())

    /** Creates a [LongDistanceFeatureQuery] boosting proximity to [origin] in [field]. */
    public fun newDistanceFeatureQuery(
        field: String,
        weight: Float,
        origin: Long,
        pivotDistance: Long,
    ): Query = LongDistanceFeatureQuery(field, origin, pivotDistance, weight)
}

/**
 * Unified 32-bit signed integer field helpers pairing a 1D point ([PackedPointField]) with sorted
 * numeric doc values ([SortedNumericDocValuesField]) and optional storage ([StoredField]),
 * matching Apache Lucene's `org.apache.lucene.document.IntField`.
 */
public object IntField {
    /**
     * Returns the fields needed to index [value] into [name] for fast point queries, doc-values
     * sorting/fallbacks, and optional stored retrieval.
     */
    public fun fields(name: String, value: Int, stored: Boolean = false): List<Field> = buildList {
        add(IntPoint.field(name, value))
        add(SortedNumericDocValuesField(name, value.toLong()))
        if (stored) add(StoredField(name, value.toString()))
    }

    /** Creates an exact-match constant-score query for [value] in [field]. */
    public fun newExactQuery(field: String, value: Int): Query =
        newRangeQuery(field, value, value)

    /**
     * Creates a 1D inclusive range query over `[lowerValue, upperValue]`, matching Lucene's
     * `IntField.newRangeQuery`.
     */
    public fun newRangeQuery(field: String, lowerValue: Int, upperValue: Int): Query {
        val fallback = IndexOrDocValuesQuery(
            indexQuery = IntPoint.newRangeQuery(field, lowerValue, upperValue),
            dvQuery = DocValuesRangeQuery(field, lowerValue.toLong(), upperValue.toLong()),
        )
        return IndexSortSortedNumericDocValuesRangeQuery(
            field = field,
            lowerValue = lowerValue.toLong(),
            upperValue = upperValue.toLong(),
            fallbackQuery = fallback,
        )
    }

    /** Creates a set query matching any of [values] in [field]. */
    public fun newSetQuery(field: String, vararg values: Int): Query =
        newSetQuery(field, values.toList())

    /** Creates an [IndexOrDocValuesQuery] over [IntPoint.newSetQuery] and [SortedNumericDocValuesSetQuery]. */
    public fun newSetQuery(field: String, values: Collection<Int>): Query =
        IndexOrDocValuesQuery(
            indexQuery = IntPoint.newSetQuery(field, values),
            dvQuery = SortedNumericDocValuesSetQuery(field, values.map { it.toLong() }),
        )

    /** Creates a [SortField.SortedNumeric] for `Int` values in [field], matching `IntField.newSortField`. */
    public fun newSortField(
        field: String,
        reverse: Boolean = false,
        selector: SortedNumericSelector = SortedNumericSelector.Min,
        missingValue: Int? = null,
    ): SortField = SortField.SortedNumeric(field, NumericSortType.Int, reverse, selector, missingValue?.toDouble())
}

/**
 * Unified 64-bit IEEE-754 double field helpers pairing a 1D point ([PackedPointField]) with
 * sortable-bit sorted numeric doc values ([SortedNumericDocValuesField]) and optional storage
 * ([StoredField]), matching Apache Lucene's `org.apache.lucene.document.DoubleField`.
 */
public object DoubleField {
    /**
     * Returns the fields needed to index [value] into [name] for fast point queries, doc-values
     * sorting/fallbacks, and optional stored retrieval.
     */
    public fun fields(name: String, value: Double, stored: Boolean = false): List<Field> = buildList {
        add(DoublePoint.field(name, value))
        add(SortedNumericDocValuesField(name, DoublePoint.sortableDoubleLong(value)))
        if (stored) add(StoredField(name, value.toString()))
    }

    /** Creates an exact-match constant-score query for [value] in [field]. */
    public fun newExactQuery(field: String, value: Double): Query =
        newRangeQuery(field, value, value)

    /**
     * Creates a 1D inclusive range query over `[lowerValue, upperValue]`, matching Lucene's
     * `DoubleField.newRangeQuery`.
     */
    public fun newRangeQuery(field: String, lowerValue: Double, upperValue: Double): Query =
        IndexOrDocValuesQuery(
            indexQuery = DoublePoint.newRangeQuery(field, lowerValue, upperValue),
            dvQuery = DocValuesRangeQuery(
                field = field,
                minValue = DoublePoint.sortableDoubleLong(lowerValue),
                maxValue = DoublePoint.sortableDoubleLong(upperValue),
            ),
        )

    /** Creates a set query matching any of [values] in [field]. */
    public fun newSetQuery(field: String, vararg values: Double): Query =
        newSetQuery(field, values.toList())

    /** Creates an [IndexOrDocValuesQuery] over [DoublePoint.newSetQuery] and [SortedNumericDocValuesSetQuery]. */
    public fun newSetQuery(field: String, values: Collection<Double>): Query =
        IndexOrDocValuesQuery(
            indexQuery = DoublePoint.newSetQuery(field, values),
            dvQuery = SortedNumericDocValuesSetQuery(field, values.map { DoublePoint.sortableDoubleLong(it) }),
        )

    /** Creates a [SortField.SortedNumeric] for `Double` values in [field], matching `DoubleField.newSortField`. */
    public fun newSortField(
        field: String,
        reverse: Boolean = false,
        selector: SortedNumericSelector = SortedNumericSelector.Min,
        missingValue: Double? = null,
    ): SortField = SortField.SortedNumeric(field, NumericSortType.Double, reverse, selector, missingValue)
}

/**
 * Unified 32-bit IEEE-754 float field helpers pairing a 1D point ([PackedPointField]) with
 * sortable-bit sorted numeric doc values ([SortedNumericDocValuesField]) and optional storage
 * ([StoredField]), matching Apache Lucene's `org.apache.lucene.document.FloatField`.
 */
public object FloatField {
    /**
     * Returns the fields needed to index [value] into [name] for fast point queries, doc-values
     * sorting/fallbacks, and optional stored retrieval.
     */
    public fun fields(name: String, value: Float, stored: Boolean = false): List<Field> = buildList {
        add(FloatPoint.field(name, value))
        add(SortedNumericDocValuesField(name, FloatPoint.sortableFloatInt(value).toLong()))
        if (stored) add(StoredField(name, value.toString()))
    }

    /** Creates an exact-match constant-score query for [value] in [field]. */
    public fun newExactQuery(field: String, value: Float): Query =
        newRangeQuery(field, value, value)

    /**
     * Creates a 1D inclusive range query over `[lowerValue, upperValue]`, matching Lucene's
     * `FloatField.newRangeQuery`.
     */
    public fun newRangeQuery(field: String, lowerValue: Float, upperValue: Float): Query =
        IndexOrDocValuesQuery(
            indexQuery = FloatPoint.newRangeQuery(field, lowerValue, upperValue),
            dvQuery = DocValuesRangeQuery(
                field = field,
                minValue = FloatPoint.sortableFloatInt(lowerValue).toLong(),
                maxValue = FloatPoint.sortableFloatInt(upperValue).toLong(),
            ),
        )

    /** Creates a set query matching any of [values] in [field]. */
    public fun newSetQuery(field: String, vararg values: Float): Query =
        newSetQuery(field, values.toList())

    /** Creates an [IndexOrDocValuesQuery] over [FloatPoint.newSetQuery] and [SortedNumericDocValuesSetQuery]. */
    public fun newSetQuery(field: String, values: Collection<Float>): Query =
        IndexOrDocValuesQuery(
            indexQuery = FloatPoint.newSetQuery(field, values),
            dvQuery = SortedNumericDocValuesSetQuery(field, values.map { FloatPoint.sortableFloatInt(it).toLong() }),
        )

    /** Creates a [SortField.SortedNumeric] for `Float` values in [field], matching `FloatField.newSortField`. */
    public fun newSortField(
        field: String,
        reverse: Boolean = false,
        selector: SortedNumericSelector = SortedNumericSelector.Min,
        missingValue: Float? = null,
    ): SortField = SortField.SortedNumeric(field, NumericSortType.Float, reverse, selector, missingValue?.toDouble())
}

/**
 * Abstract base query matching documents whose packed point field falls within at least one of
 * [rangeClauses] (inclusive, logically ORed together), matching Apache Lucene's
 * `org.apache.lucene.sandbox.search.MultiRangeQuery`.
 */
public abstract class MultiRangeQuery(
    /** Indexed point field name. */
    public val field: String,
    /** Number of point dimensions (`>= 1`). */
    public val numDims: Int,
    /** Number of bytes per dimension (`>= 1`). */
    public val bytesPerDim: Int,
    clauses: List<RangeClause>,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost) { ctx ->
            val docs = HashSet<Int>()
            ctx.reader.visitPoints(field) { d, packed -> if (matches(packed)) docs.add(d) }
            docs.asSequence()
        }

    /** Rewrites empty [MultiRangeQuery] to [MatchNoDocsQuery]. */
    override fun rewrite(searcher: IndexSearcher): Query =
        if (rangeClauses.isEmpty()) MatchNoDocsQuery else this

    /** Visits this query as a field-filtered leaf in [visitor]. */
    override fun visit(visitor: QueryVisitor) {
        if (visitor.acceptField(field)) visitor.visitLeaf(this)
    }


    /** Single packed N-dimensional inclusive `[lowerValue, upperValue]` clause. */
    public class RangeClause(
        lowerValue: ByteArray,
        upperValue: ByteArray,
    ) {
        /** Copy of inclusive packed lower-bound bytes. */
        public val lowerValue: ByteArray = lowerValue.copyOf()

        /** Copy of inclusive packed upper-bound bytes. */
        public val upperValue: ByteArray = upperValue.copyOf()

        override fun equals(other: Any?): Boolean =
            this === other || (
                other is RangeClause &&
                    lowerValue.contentEquals(other.lowerValue) &&
                    upperValue.contentEquals(other.upperValue)
                )

        override fun hashCode(): Int =
            31 * lowerValue.contentHashCode() + upperValue.contentHashCode()

        override fun toString(): String =
            "[${lowerValue.contentToString()}..${upperValue.contentToString()}]"
    }

    /** Accumulating builder for constructing a [MultiRangeQuery]. */
    public abstract class Builder(
        protected val field: String,
        protected val bytesPerDim: Int,
        protected val numDims: Int,
    ) {
        protected val clauses: MutableList<RangeClause> = ArrayList()

        init {
            require(field.isNotEmpty()) { "field should not be empty" }
            require(bytesPerDim > 0) { "bytesPerDim should be a valid value" }
            require(numDims > 0) { "numDims should be a valid value" }
        }

        /** Adds an already-constructed [RangeClause] to this builder. */
        public open fun add(clause: RangeClause): Builder {
            checkArgs(clause.lowerValue, clause.upperValue)
            clauses.add(clause)
            return this
        }

        /** Validates packed bounds and appends a [RangeClause] to this builder. */
        public open fun add(lowerValue: ByteArray, upperValue: ByteArray): Builder {
            checkArgs(lowerValue, upperValue)
            return add(RangeClause(lowerValue, upperValue))
        }

        private fun checkArgs(lowerValue: ByteArray, upperValue: ByteArray) {
            val expected = numDims * bytesPerDim
            require(lowerValue.size == expected && upperValue.size == expected) {
                "lowerValue and upperValue must each have $expected bytes"
            }
        }

        /** Builds the configured [MultiRangeQuery] (or simplified [Query] when empty). */
        public abstract fun build(): Query
    }

    /** Immutable snapshot of the disjunctive [RangeClause]s evaluated by this query. */
    public val rangeClauses: List<RangeClause> = clauses.map { RangeClause(it.lowerValue, it.upperValue) }

    init {
        require(field.isNotEmpty()) { "field must not be empty" }
        require(numDims > 0) { "numDims must be > 0" }
        require(bytesPerDim > 0) { "bytesPerDim must be > 0" }
        val expected = numDims * bytesPerDim
        for (c in rangeClauses) {
            require(c.lowerValue.size == expected && c.upperValue.size == expected) {
                "clause bounds must match numDims * bytesPerDim ($expected)"
            }
        }
    }

    /**
     * Returns `true` if [packedPoint] matches all dimensions of at least one clause in
     * [rangeClauses].
     */
    public fun matches(packedPoint: ByteArray): Boolean {
        val expected = numDims * bytesPerDim
        if (packedPoint.size != expected) return false
        for (c in rangeClauses) {
            var ok = true
            for (d in 0 until numDims) {
                val off = d * bytesPerDim
                if (BinaryPoint.compareUnsignedSlice(packedPoint, off, c.lowerValue, off, bytesPerDim) < 0 ||
                    BinaryPoint.compareUnsignedSlice(packedPoint, off, c.upperValue, off, bytesPerDim) > 0
                ) {
                    ok = false
                    break
                }
            }
            if (ok) return true
        }
        return false
    }

    /** Formats a single-dimension packed [value] for [toString]. */
    protected open fun toString(dimension: Int, value: ByteArray): String = value.contentToString()

    override fun equals(other: Any?): Boolean =
        this === other || (
            other != null &&
                this::class == other::class &&
                other is MultiRangeQuery &&
                field == other.field &&
                numDims == other.numDims &&
                bytesPerDim == other.bytesPerDim &&
                rangeClauses == other.rangeClauses
            )

    override fun hashCode(): Int {
        var result = this::class.hashCode()
        result = 31 * result + field.hashCode()
        result = 31 * result + numDims
        result = 31 * result + bytesPerDim
        result = 31 * result + rangeClauses.hashCode()
        return result
    }

    override fun toString(): String = buildString {
        append(field).append(":{")
        rangeClauses.forEachIndexed { cIdx, c ->
            if (cIdx > 0) append(", ")
            append('[')
            for (d in 0 until numDims) {
                if (d > 0) append(',')
                val off = d * bytesPerDim
                append(toString(d, c.lowerValue.copyOfRange(off, off + bytesPerDim)))
                append(" TO ")
                append(toString(d, c.upperValue.copyOfRange(off, off + bytesPerDim)))
            }
            append(']')
        }
        append('}')
    }
}
