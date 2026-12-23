package com.oddlyclever.kucene.spatial.shape

/**
 * Pure-Kotlin Geohash encoding, decoding, and cell sizing helpers matching Spatial4j's
 * `GeohashUtils`.
 */
public object GeohashUtils {
    /** Base-32 geohash alphabet ordered lexicographically by ASCII code point. */
    public val BASE_32: CharArray = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7',
        '8', '9', 'b', 'c', 'd', 'e', 'f', 'g',
        'h', 'j', 'k', 'm', 'n', 'p', 'q', 'r',
        's', 't', 'u', 'v', 'w', 'x', 'y', 'z',
    )

    /** Maximum useful geohash character length for IEEE-754 doubles. */
    public const val MAX_PRECISION: Int = 24

    private val BASE_32_IDX: IntArray = IntArray(128) { -1 }.apply {
        for (i in BASE_32.indices) {
            this[BASE_32[i].code] = i
        }
    }

    private val BITS = intArrayOf(16, 8, 4, 2, 1)

    private val hashLenToLatHeight: DoubleArray = DoubleArray(MAX_PRECISION + 1)
    private val hashLenToLonWidth: DoubleArray = DoubleArray(MAX_PRECISION + 1)

    init {
        var latH = 180.0
        var lonW = 360.0
        hashLenToLatHeight[0] = latH
        hashLenToLonWidth[0] = lonW
        var even = true
        for (i in 1..MAX_PRECISION) {
            if (even) {
                lonW /= 8.0
                latH /= 4.0
            } else {
                lonW /= 4.0
                latH /= 8.0
            }
            even = !even
            hashLenToLatHeight[i] = latH
            hashLenToLonWidth[i] = lonW
        }
    }

    /** Encodes [latitude] and [longitude] into a base-32 geohash of [precision] characters. */
    public fun encodeLatLon(
        latitude: Double,
        longitude: Double,
        precision: Int = 12,
    ): String {
        val latInterval = doubleArrayOf(-90.0, 90.0)
        val lonInterval = doubleArrayOf(-180.0, 180.0)
        val geohash = StringBuilder(precision)
        var isEven = true
        var bit = 0
        var ch = 0

        while (geohash.length < precision) {
            val mid: Double
            if (isEven) {
                mid = (lonInterval[0] + lonInterval[1]) / 2.0
                if (longitude >= mid) {
                    ch = ch or BITS[bit]
                    lonInterval[0] = mid
                } else {
                    lonInterval[1] = mid
                }
            } else {
                mid = (latInterval[0] + latInterval[1]) / 2.0
                if (latitude >= mid) {
                    ch = ch or BITS[bit]
                    latInterval[0] = mid
                } else {
                    latInterval[1] = mid
                }
            }
            isEven = !isEven
            if (bit < 4) {
                bit++
            } else {
                geohash.append(BASE_32[ch])
                bit = 0
                ch = 0
            }
        }
        return geohash.toString()
    }

    /** Decodes [geohash] into its center [Point] within [ctx]. */
    public fun decode(geohash: String, ctx: SpatialContext): Point {
        val rect = decodeBoundary(geohash, ctx)
        val lat = (rect.getMinY() + rect.getMaxY()) / 2.0
        val lon = (rect.getMinX() + rect.getMaxX()) / 2.0
        return ctx.getShapeFactory().pointXY(lon, lat)
    }

    /** Decodes [geohash] into its bounding [Rectangle] within [ctx]. */
    public fun decodeBoundary(geohash: String, ctx: SpatialContext): Rectangle {
        var minY = -90.0
        var maxY = 90.0
        var minX = -180.0
        var maxX = 180.0
        var isEven = true

        for (i in geohash.indices) {
            val code = geohash[i].code
            val cd = if (code in BASE_32_IDX.indices) BASE_32_IDX[code] else -1
            require(cd >= 0) { "Invalid geohash character '${geohash[i]}' in $geohash" }
            for (mask in BITS) {
                if (isEven) {
                    val mid = (minX + maxX) / 2.0
                    if ((cd and mask) != 0) minX = mid else maxX = mid
                } else {
                    val mid = (minY + maxY) / 2.0
                    if ((cd and mask) != 0) minY = mid else maxY = mid
                }
                isEven = !isEven
            }
        }
        return ctx.getShapeFactory().rect(minX, maxX, minY, maxY)
    }

    /** Returns the sorted list of all 32 immediate child geohashes of [geohash]. */
    public fun getSubGeohashes(geohash: String): Array<String> =
        Array(BASE_32.size) { i -> geohash + BASE_32[i] }

    /** Returns `[latHeight, lonWidth]` in degrees for a geohash of length [hashLen]. */
    public fun lookupDegreesSizeForHashLen(hashLen: Int): DoubleArray {
        val clamped = hashLen.coerceIn(0, MAX_PRECISION)
        return doubleArrayOf(hashLenToLatHeight[clamped], hashLenToLonWidth[clamped])
    }

    /** Returns the shortest geohash length whose cell dimensions fit within `(lonWidth, latHeight)`. */
    public fun lookupHashLenForWidthHeight(lonWidth: Double, latHeight: Double): Int {
        for (len in 1 until MAX_PRECISION) {
            val h = hashLenToLatHeight[len]
            val w = hashLenToLonWidth[len]
            if (h <= latHeight && w <= lonWidth) {
                return len
            }
        }
        return MAX_PRECISION
    }
}
