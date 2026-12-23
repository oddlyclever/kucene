package com.oddlyclever.kucene

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A latitude/longitude point indexed for geo queries ([LatLonQuery]), like Lucene's `LatLonPoint`. The
 * coordinates are quantized to 32 bits each with [GeoEncoding], exactly as Lucene stores them, so a query
 * sees the same (slightly rounded) location Lucene would.
 */
public data class LatLonPointField(
    override val name: String,
    public val latitude: Double,
    public val longitude: Double,
) : Field {
    init {
        GeoEncoding.checkLatitude(latitude)
        GeoEncoding.checkLongitude(longitude)
    }

    override val value: String get() = "$latitude,$longitude"
    override val stored: Boolean = false
}

/**
 * A closed polygon of latitude/longitude vertices, with optional holes, like Lucene's `geo.Polygon`. The
 * first and last vertex must be the same point. Points on an edge count as inside, and points inside a
 * hole (or on its edge) as outside, matching Lucene's `Polygon2D`.
 */
public class Polygon(
    public val lats: DoubleArray,
    public val lons: DoubleArray,
    public val holes: List<Polygon> = emptyList(),
) : LatLonGeometry() {
    init {
        require(lats.size == lons.size) { "lats and lons must be equal length" }
        require(lats.size >= 4) { "at least 4 polygon points required" }
        require(lats.first() == lats.last() && lons.first() == lons.last()) { "first and last points of the polygon must be the same (it must close itself)" }
        for (lat in lats) GeoEncoding.checkLatitude(lat)
        for (lon in lons) GeoEncoding.checkLongitude(lon)
        require(holes.all { it.holes.isEmpty() }) { "holes may not contain holes: polygons may not nest" }
    }

    /** The number of vertices, including the closing one, like Lucene's `Polygon.numPoints`. */
    public fun numPoints(): Int = lats.size

    /** A copy of the vertex latitudes, like Lucene's `Polygon.getPolyLats`. */
    public fun getPolyLats(): DoubleArray = lats.copyOf()

    /** The latitude of [vertex], like Lucene's `Polygon.getPolyLat`. */
    public fun getPolyLat(vertex: Int): Double = lats[vertex]

    /** A copy of the vertex longitudes, like Lucene's `Polygon.getPolyLons`. */
    public fun getPolyLons(): DoubleArray = lons.copyOf()

    /** The longitude of [vertex], like Lucene's `Polygon.getPolyLon`. */
    public fun getPolyLon(vertex: Int): Double = lons[vertex]

    /** The number of holes, like Lucene's `Polygon.numHoles`. */
    public fun numHoles(): Int = holes.size

    /** The outer ring's winding order from its signed area, like Lucene's `Polygon.getWindingOrder`. */
    public fun getWindingOrder(): GeoUtils.WindingOrder {
        var windingSum = 0.0
        val n = lats.size - 1
        var j = 0
        for (i in 1 until n) {
            windingSum += (lons[j] - lons[n]) * (lats[i] - lats[n]) - (lats[j] - lats[n]) * (lons[i] - lons[n])
            j = i
        }
        return if (windingSum < 0) GeoUtils.WindingOrder.CCW else GeoUtils.WindingOrder.CW
    }

    internal val minLat = lats.min()
    internal val maxLat = lats.max()
    internal val minLon = lons.min()
    internal val maxLon = lons.max()

    /** Lucene's `Polygon2D.contains(lon, lat)`. */
    internal fun contains(lat: Double, lon: Double): Boolean {
        if (lon < minLon || lon > maxLon || lat < minLat || lat > maxLat) return false
        if (!ringContains(lat, lon)) return false
        return holes.none { it.contains(lat, lon) }
    }

    /**
     * Lucene's `EdgeTree.containsPnPoly` over every edge: a point on an edge is inside; otherwise it is inside
     * when a ray towards decreasing longitude crosses the ring an odd number of times.
     */
    private fun ringContains(y: Double, x: Double): Boolean {
        var inside = false
        for (i in 0 until lats.size - 1) {
            val x1 = lons[i]
            val y1 = lats[i]
            val x2 = lons[i + 1]
            val y2 = lats[i + 1]
            if ((y == y1 && y == y2) || ((y <= y1 && y >= y2) != (y >= y1 && y <= y2))) {
                if ((x == x1 && x == x2) || (((x <= x1 && x >= x2) != (x >= x1 && x <= x2)) && orient(x1, y1, x2, y2, x, y) == 0)) {
                    return true
                } else if ((y1 > y) != (y2 > y)) {
                    if (x < (x2 - x1) * (y - y1) / (y2 - y1) + x1) inside = !inside
                }
            }
        }
        return inside
    }

    private fun orient(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Int {
        val v1 = (bx - ax) * (cy - ay)
        val v2 = (cx - ax) * (by - ay)
        return if (v1 > v2) 1 else if (v1 < v2) -1 else 0
    }

    /** Formats this polygon (outer ring and any holes) as a GeoJSON coordinate ring array string. */
    public fun toGeoJSON(): String {
        val sb = StringBuilder()
        sb.append('[')
        sb.append(verticesToGeoJSON(lats, lons))
        for (hole in holes) {
            sb.append(',')
            sb.append(verticesToGeoJSON(hole.lats, hole.lons))
        }
        sb.append(']')
        return sb.toString()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Polygon) return false
        return lats.contentEquals(other.lats) && lons.contentEquals(other.lons) && holes == other.holes
    }

    override fun hashCode(): Int {
        var result = lats.contentHashCode()
        result = 31 * result + lons.contentHashCode()
        result = 31 * result + holes.hashCode()
        return result
    }

    override fun toString(): String {
        val sb = StringBuilder("Polygon")
        for (i in lats.indices) {
            sb.append('[').append(lats[i]).append(", ").append(lons[i]).append("] ")
        }
        if (holes.isNotEmpty()) {
            sb.append(", holes=").append(holes)
        }
        return sb.toString()
    }

    public companion object {
        /** Formats [lats] and [lons] pairs as a single GeoJSON ring array string `[[lon, lat], ...]`. */
        public fun verticesToGeoJSON(lats: DoubleArray, lons: DoubleArray): String {
            val sb = StringBuilder()
            sb.append('[')
            for (i in lats.indices) {
                sb.append('[').append(lons[i]).append(", ").append(lats[i]).append(']')
                if (i != lats.lastIndex) {
                    sb.append(", ")
                }
            }
            sb.append(']')
            return sb.toString()
        }

        /**
         * Parses a standard GeoJSON `Polygon`, `MultiPolygon`, `Feature`, or single-geometry
         * `FeatureCollection` string into an array of [Polygon] instances.
         *
         * @throws GeoParseException if [geojson] is malformed or unsupported.
         */
        public fun fromGeoJSON(geojson: String): Array<Polygon> = SimpleGeoJSONPolygonParser(geojson).parse()
    }
}

/** The region a [LatLonQuery] matches. */
public sealed interface GeoShape {
    /**
     * A latitude/longitude box, like Lucene's `LatLonPoint.newBoxQuery`. When [maxLongitude] is less than
     * [minLongitude] the box crosses the dateline.
     */
    public data class Box(
        public val minLatitude: Double,
        public val maxLatitude: Double,
        public val minLongitude: Double,
        public val maxLongitude: Double,
    ) : GeoShape {
        init {
            GeoEncoding.checkLatitude(minLatitude)
            GeoEncoding.checkLatitude(maxLatitude)
            GeoEncoding.checkLongitude(minLongitude)
            GeoEncoding.checkLongitude(maxLongitude)
        }
    }

    /** Points within [radiusMeters] of a center, like Lucene's `LatLonPoint.newDistanceQuery`. */
    public data class Distance(
        public val latitude: Double,
        public val longitude: Double,
        public val radiusMeters: Double,
    ) : GeoShape {
        init {
            GeoEncoding.checkLatitude(latitude)
            GeoEncoding.checkLongitude(longitude)
            require(radiusMeters.isFinite() && radiusMeters >= 0) { "radiusMeters: '$radiusMeters' is invalid" }
        }
    }

    /** Points inside any of [polygons], like Lucene's `LatLonPoint.newPolygonQuery`. */
    public data class Polygons(public val polygons: List<Polygon>) : GeoShape {
        init {
            require(polygons.isNotEmpty()) { "polygons must not be empty" }
        }
    }
}

/**
 * Matches documents with a [LatLonPointField] in [field] inside [shape], with a constant score of 1, as
 * Lucene's `LatLonPoint` box, distance and polygon queries do, with the same hits: the same encoding,
 * bounding boxes, haversine ([SloppyMath]) and point-in-polygon rules.
 */
public data class LatLonQuery(public val field: String, public val shape: GeoShape) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val m = matcher()
        return ConstantIteratorWeight(this, boost, toString()) { ctx -> ctx.reader.latLonPoints(field, m.boxes, m.test) }
    }


    /** The encoded-point test for [shape] and the encoded boxes that bound it. */
    internal fun matcher(): GeoMatcher = GeoMatcher.of(shape)
}

/** An encoded-coordinate test plus the encoded boxes that bound it, for pruning a BKD tree. */
internal class GeoMatcher(
    /** Encoded `(minLat, maxLat, minLon, maxLon)` boxes, inclusive; a dateline crossing yields two. */
    val boxes: List<IntArray>,
    val test: (lat: Int, lon: Int) -> Boolean,
) {
    companion object {
        fun of(shape: GeoShape): GeoMatcher = when (shape) {
            is GeoShape.Box -> box(shape)
            is GeoShape.Distance -> distance(shape)
            is GeoShape.Polygons -> polygons(shape)
        }

        private fun box(b: GeoShape.Box): GeoMatcher {
            var minLon = b.minLongitude
            if (b.minLatitude == 90.0) return GeoMatcher(emptyList()) { _, _ -> false }
            if (minLon == 180.0) {
                if (b.maxLongitude == 180.0) return GeoMatcher(emptyList()) { _, _ -> false }
                if (b.maxLongitude < minLon) minLon = -180.0
            }
            val minLat = GeoEncoding.encodeLatitudeCeil(b.minLatitude)
            val maxLat = GeoEncoding.encodeLatitude(b.maxLatitude)
            val lo = GeoEncoding.encodeLongitudeCeil(minLon)
            val hi = GeoEncoding.encodeLongitude(b.maxLongitude)
            val boxes = if (b.maxLongitude < minLon) {
                listOf(intArrayOf(minLat, maxLat, Int.MIN_VALUE, hi), intArrayOf(minLat, maxLat, lo, Int.MAX_VALUE))
            } else {
                listOf(intArrayOf(minLat, maxLat, lo, hi))
            }
            return GeoMatcher(boxes) { lat, lon -> boxes.any { lat >= it[0] && lat <= it[1] && lon >= it[2] && lon <= it[3] } }
        }

        private fun distance(d: GeoShape.Distance): GeoMatcher {
            val bbox = GeoEncoding.boundingBox(d.latitude, d.longitude, d.radiusMeters)
            val key = SloppyMath.distanceQuerySortKey(d.radiusMeters)
            val boxes = boundingBoxes(bbox[0], bbox[1], bbox[2], bbox[3])
            return GeoMatcher(boxes) { lat, lon ->
                SloppyMath.haversinSortKey(GeoEncoding.decodeLatitude(lat), GeoEncoding.decodeLongitude(lon), d.latitude, d.longitude) <= key
            }
        }

        private fun polygons(p: GeoShape.Polygons): GeoMatcher {
            val boxes = p.polygons.flatMap { boundingBoxes(it.minLat, it.maxLat, it.minLon, it.maxLon) }
            return GeoMatcher(boxes) { lat, lon ->
                val y = GeoEncoding.decodeLatitude(lat)
                val x = GeoEncoding.decodeLongitude(lon)
                p.polygons.any { it.contains(y, x) }
            }
        }

        /** Encoded boxes covering a degree box, outward (ceil for minimums), split at the dateline. */
        private fun boundingBoxes(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): List<IntArray> {
            val lat0 = GeoEncoding.encodeLatitudeCeil(minLat)
            val lat1 = GeoEncoding.encodeLatitude(maxLat)
            if (lat1 < lat0) return emptyList()
            val lon0 = GeoEncoding.encodeLongitudeCeil(minLon)
            val lon1 = GeoEncoding.encodeLongitude(maxLon)
            return if (maxLon < minLon) {
                listOf(intArrayOf(lat0, lat1, Int.MIN_VALUE, lon1), intArrayOf(lat0, lat1, lon0, Int.MAX_VALUE))
            } else if (lon1 < lon0) {
                emptyList()
            } else {
                listOf(intArrayOf(lat0, lat1, lon0, lon1))
            }
        }
    }
}

/**
 * Lucene's `GeoEncodingUtils`: latitudes and longitudes quantized to 32-bit integers (about 1cm), and
 * the doc-value packing `LatLonDocValuesField` uses.
 */
public object GeoEncoding {
    private const val BITS = 32
    private val LAT_SCALE = (1L shl BITS) / 180.0
    private val LAT_DECODE = 1 / LAT_SCALE
    private val LON_SCALE = (1L shl BITS) / 360.0
    private val LON_DECODE = 1 / LON_SCALE

    /** Lucene's `encodeLatitude`: the cell containing [latitude], rounding down. */
    public fun encodeLatitude(latitude: Double): Int {
        checkLatitude(latitude)
        val lat = if (latitude == 90.0) Double.fromBits(latitude.toRawBits() - 1) else latitude
        return floor(lat / LAT_DECODE).toInt()
    }

    /** Lucene's `encodeLatitudeCeil`: rounding up, for the low end of a range. */
    public fun encodeLatitudeCeil(latitude: Double): Int {
        checkLatitude(latitude)
        val lat = if (latitude == 90.0) Double.fromBits(latitude.toRawBits() - 1) else latitude
        return ceil(lat / LAT_DECODE).toInt()
    }

    /** Lucene's `encodeLongitude`. */
    public fun encodeLongitude(longitude: Double): Int {
        checkLongitude(longitude)
        val lon = if (longitude == 180.0) Double.fromBits(longitude.toRawBits() - 1) else longitude
        return floor(lon / LON_DECODE).toInt()
    }

    /** Lucene's `encodeLongitudeCeil`. */
    public fun encodeLongitudeCeil(longitude: Double): Int {
        checkLongitude(longitude)
        val lon = if (longitude == 180.0) Double.fromBits(longitude.toRawBits() - 1) else longitude
        return ceil(lon / LON_DECODE).toInt()
    }

    /** Lucene's `decodeLatitude`. */
    public fun decodeLatitude(encoded: Int): Double = encoded * LAT_DECODE

    /** Lucene's `decodeLongitude`. */
    public fun decodeLongitude(encoded: Int): Double = encoded * LON_DECODE

    /** `LatLonDocValuesField`'s packing: encoded latitude in the high half, longitude in the low half. */
    public fun encodeDocValue(latitude: Double, longitude: Double): Long =
        (encodeLatitude(latitude).toLong() shl 32) or (encodeLongitude(longitude).toLong() and 0xFFFFFFFFL)

    /** Validates a latitude, as Lucene's `GeoUtils.checkLatitude`. */
    public fun checkLatitude(latitude: Double) {
        require(!latitude.isNaN() && latitude >= -90.0 && latitude <= 90.0) { "invalid latitude $latitude; must be between -90.0 and 90.0" }
    }

    /** Validates a longitude, as Lucene's `GeoUtils.checkLongitude`. */
    public fun checkLongitude(longitude: Double) {
        require(!longitude.isNaN() && longitude >= -180.0 && longitude <= 180.0) { "invalid longitude $longitude; must be between -180.0 and 180.0" }
    }

    private const val EARTH_MEAN_RADIUS_METERS = 6_371_008.7714

    /**
     * Lucene's `Rectangle.fromPointDistance`: `(minLat, maxLat, minLon, maxLon)` in degrees; the longitude
     * range wraps (min > max) when it crosses the dateline.
     */
    internal fun boundingBox(centerLat: Double, centerLon: Double, radiusMeters: Double): DoubleArray {
        val minLatRad = toRadians(-90.0)
        val maxLatRad = toRadians(90.0)
        val minLonRad = toRadians(-180.0)
        val maxLonRad = toRadians(180.0)
        val radLat = toRadians(centerLat)
        val radLon = toRadians(centerLon)
        val radDistance = (radiusMeters + 7E-2) / EARTH_MEAN_RADIUS_METERS
        var minLat = radLat - radDistance
        var maxLat = radLat + radDistance
        var minLon: Double
        var maxLon: Double
        if (minLat > minLatRad && maxLat < maxLatRad) {
            val deltaLon = SloppyMath.asin(SloppyMath.sin(radDistance) / SloppyMath.cos(radLat))
            minLon = radLon - deltaLon
            if (minLon < minLonRad) minLon += 2.0 * PI
            maxLon = radLon + deltaLon
            if (maxLon > maxLonRad) maxLon -= 2.0 * PI
        } else {
            minLat = max(minLat, minLatRad)
            maxLat = min(maxLat, maxLatRad)
            minLon = minLonRad
            maxLon = maxLonRad
        }
        return doubleArrayOf(toDegrees(minLat), toDegrees(maxLat), toDegrees(minLon), toDegrees(maxLon))
    }

    // Java's Math.toRadians/toDegrees, operation for operation.
    private const val DEGREES_TO_RADIANS = 0.017453292519943295
    private const val RADIANS_TO_DEGREES = 57.29577951308232

    internal fun toRadians(deg: Double): Double = deg * DEGREES_TO_RADIANS

    internal fun toDegrees(rad: Double): Double = rad * RADIANS_TO_DEGREES
}

/**
 * Lucene's `SloppyMath`: a fast haversine distance built on table-driven `cos` and `asin`. The tables are
 * filled with an fdlibm port ([Fdlibm]), as Lucene fills them with `StrictMath`, so sort keys and distances
 * are bit-identical to Lucene's on every platform.
 */
public object SloppyMath {
    private const val TO_METERS = 6_371_008.7714
    private const val ONE_DIV_F2 = 1 / 2.0
    private const val ONE_DIV_F3 = 1 / 6.0
    private const val ONE_DIV_F4 = 1 / 24.0
    private val PIO2_HI = Double.fromBits(0x3FF921FB54400000L)
    private val PIO2_LO = Double.fromBits(0x3DD0B4611A626331L)
    private val TWOPI_HI = 4 * PIO2_HI
    private val TWOPI_LO = 4 * PIO2_LO
    private const val SIN_COS_TABS_SIZE = (1 shl 11) + 1
    private val SIN_COS_DELTA_HI = TWOPI_HI / (SIN_COS_TABS_SIZE - 1)
    private val SIN_COS_DELTA_LO = TWOPI_LO / (SIN_COS_TABS_SIZE - 1)
    private val SIN_COS_INDEXER = 1 / (SIN_COS_DELTA_HI + SIN_COS_DELTA_LO)
    private val SIN_COS_MAX_VALUE_FOR_INT_MODULO = ((Int.MAX_VALUE shr 9) / SIN_COS_INDEXER) * 0.99
    private val ASIN_MAX_VALUE_FOR_TABS = Fdlibm.sin(GeoEncoding.toRadians(73.0))
    private const val ASIN_TABS_SIZE = (1 shl 13) + 1
    private val ASIN_DELTA = ASIN_MAX_VALUE_FOR_TABS / (ASIN_TABS_SIZE - 1)
    private val ASIN_INDEXER = 1 / ASIN_DELTA
    private val ASIN_PIO2_HI = Double.fromBits(0x3FF921FB54442D18L)
    private val ASIN_PIO2_LO = Double.fromBits(0x3C91A62633145C07L)
    private val ASIN_PS0 = Double.fromBits(0x3fc5555555555555L)
    private val ASIN_PS1 = Double.fromBits(0xbfd4d61203eb6f7dUL.toLong())
    private val ASIN_PS2 = Double.fromBits(0x3fc9c1550e884455L)
    private val ASIN_PS3 = Double.fromBits(0xbfa48228b5688f3bUL.toLong())
    private val ASIN_PS4 = Double.fromBits(0x3f49efe07501b288L)
    private val ASIN_PS5 = Double.fromBits(0x3f023de10dfdf709L)
    private val ASIN_QS1 = Double.fromBits(0xc0033a271c8a2d4bUL.toLong())
    private val ASIN_QS2 = Double.fromBits(0x40002ae59c598ac8L)
    private val ASIN_QS3 = Double.fromBits(0xbfe6066c1b8d0159UL.toLong())
    private val ASIN_QS4 = Double.fromBits(0x3fb3b8c5b12e9282L)

    private val sinTab = DoubleArray(SIN_COS_TABS_SIZE)
    private val cosTab = DoubleArray(SIN_COS_TABS_SIZE)
    private val asinTab = DoubleArray(ASIN_TABS_SIZE)
    private val asinDer1 = DoubleArray(ASIN_TABS_SIZE)
    private val asinDer2 = DoubleArray(ASIN_TABS_SIZE)
    private val asinDer3 = DoubleArray(ASIN_TABS_SIZE)
    private val asinDer4 = DoubleArray(ASIN_TABS_SIZE)

    init {
        val piIndex = (SIN_COS_TABS_SIZE - 1) / 2
        for (i in 0 until SIN_COS_TABS_SIZE) {
            val angle = i * SIN_COS_DELTA_HI + i * SIN_COS_DELTA_LO
            var s = Fdlibm.sin(angle)
            var c = Fdlibm.cos(angle)
            when (i) {
                piIndex, 2 * piIndex -> s = 0.0
                piIndex / 2, 3 * piIndex / 2 -> c = 0.0
            }
            sinTab[i] = s
            cosTab[i] = c
        }
        for (i in 0 until ASIN_TABS_SIZE) {
            val x = i * ASIN_DELTA
            asinTab[i] = Fdlibm.asin(x)
            val inv = 1.0 / (1 - x * x)
            val inv05 = sqrt(inv)
            val inv15 = inv05 * inv
            val inv25 = inv15 * inv
            val inv35 = inv25 * inv
            asinDer1[i] = inv05
            asinDer2[i] = (x * inv15) * ONE_DIV_F2
            asinDer3[i] = ((1 + 2 * x * x) * inv25) * ONE_DIV_F3
            asinDer4[i] = ((5 + 2 * x * (2 + x * (5 - 2 * x))) * inv35) * ONE_DIV_F4
        }
    }

    /** Lucene's `haversinMeters(lat1, lon1, lat2, lon2)`. */
    public fun haversinMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double = haversinMeters(haversinSortKey(lat1, lon1, lat2, lon2))

    /** Lucene's `haversinMeters(sortKey)`: the distance a sort key stands for. */
    public fun haversinMeters(sortKey: Double): Double = TO_METERS * 2 * asin(min(1.0, sqrt(sortKey * 0.5)))

    /** Lucene's `haversinSortKey`: monotone in distance, cheaper to compute, with the low 3 bits cleared. */
    public fun haversinSortKey(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val x1 = GeoEncoding.toRadians(lat1)
        val x2 = GeoEncoding.toRadians(lat2)
        val h1 = 1 - cos(x1 - x2)
        val h2 = 1 - cos(GeoEncoding.toRadians(lon1 - lon2))
        val h = h1 + cos(x1) * cos(x2) * h2
        return Double.fromBits(h.toRawBits() and -0x8L)
    }

    /** Lucene's `GeoUtils.distanceQuerySortKey`: the smallest sort key whose distance is at least [radius]. */
    public fun distanceQuerySortKey(radius: Double): Double {
        val infinite = haversinMeters(Double.MAX_VALUE)
        if (radius >= infinite) return infinite
        var lo = 0L
        var hi = Double.MAX_VALUE.toRawBits()
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val sortKey = Double.fromBits(mid)
            val midRadius = haversinMeters(sortKey)
            when {
                midRadius == radius -> return sortKey
                midRadius > radius -> hi = mid - 1
                else -> lo = mid + 1
            }
        }
        return Double.fromBits(lo)
    }

    /** Lucene's table-driven `cos`. */
    public fun cos(angle: Double): Double {
        var a = angle
        if (a < 0.0) a = -a
        if (a > SIN_COS_MAX_VALUE_FOR_INT_MODULO) return kotlin.math.cos(a)
        var index = (a * SIN_COS_INDEXER + 0.5).toInt()
        val delta = (a - index * SIN_COS_DELTA_HI) - index * SIN_COS_DELTA_LO
        index = index and (SIN_COS_TABS_SIZE - 2)
        val c = cosTab[index]
        val s = sinTab[index]
        return c + delta * (-s + delta * (-c * ONE_DIV_F2 + delta * (s * ONE_DIV_F3 + delta * c * ONE_DIV_F4)))
    }

    /** Lucene's `sin`, via [cos]. */
    public fun sin(a: Double): Double = cos(a - PI / 2)

    /** Lucene's table-driven `asin`. */
    public fun asin(value: Double): Double {
        var a = value
        val negate = a < 0.0
        if (negate) a = -a
        if (a <= ASIN_MAX_VALUE_FOR_TABS) {
            val index = (a * ASIN_INDEXER + 0.5).toInt()
            val delta = a - index * ASIN_DELTA
            val result = asinTab[index] + delta * (asinDer1[index] + delta * (asinDer2[index] + delta * (asinDer3[index] + delta * asinDer4[index])))
            return if (negate) -result else result
        }
        if (a < 1.0) {
            val t = (1.0 - a) * 0.5
            val p = t * (ASIN_PS0 + t * (ASIN_PS1 + t * (ASIN_PS2 + t * (ASIN_PS3 + t * (ASIN_PS4 + t * ASIN_PS5)))))
            val q = 1.0 + t * (ASIN_QS1 + t * (ASIN_QS2 + t * (ASIN_QS3 + t * ASIN_QS4)))
            val s = sqrt(t)
            val z = s + s * (p / q)
            val result = ASIN_PIO2_HI - ((z + z) - ASIN_PIO2_LO)
            return if (negate) -result else result
        }
        return if (a == 1.0) (if (negate) -PI / 2 else PI / 2) else Double.NaN
    }
}

/**
 * A pure-Kotlin port of the fdlibm `sin`, `cos` and `asin` that Java's `StrictMath` uses, so the
 * [SloppyMath] lookup tables come out bit-identical to Lucene's on every platform. Argument reduction is
 * the classic `__ieee754_rem_pio2` medium path, which covers the angles the tables need (|x| < 2^20 * pi/2).
 */
internal object Fdlibm {
    private fun hi(x: Double): Int = (x.toRawBits() ushr 32).toInt()

    private fun lo(x: Double): Int = x.toRawBits().toInt()

    private fun withLowZero(x: Double): Double = Double.fromBits(x.toRawBits() and -0x100000000L)

    private fun fromHi(h: Int): Double = Double.fromBits(h.toLong() shl 32)

    private const val S1 = -1.66666666666666324348e-01
    private const val S2 = 8.33333333332248946124e-03
    private const val S3 = -1.98412698298579493134e-04
    private const val S4 = 2.75573137070700676789e-06
    private const val S5 = -2.50507602534068634195e-08
    private const val S6 = 1.58969099521155010221e-10

    private fun kernelSin(x: Double, y: Double, iy: Int): Double {
        val ix = hi(x) and 0x7fffffff
        if (ix < 0x3e400000 && x.toInt() == 0) return x
        val z = x * x
        val v = z * x
        val r = S2 + z * (S3 + z * (S4 + z * (S5 + z * S6)))
        return if (iy == 0) x + v * (S1 + z * r) else x - ((z * (0.5 * y - v * r) - y) - v * S1)
    }

    private const val C1 = 4.16666666666666019037e-02
    private const val C2 = -1.38888888888741095749e-03
    private const val C3 = 2.48015872894767294178e-05
    private const val C4 = -2.75573143513906633035e-07
    private const val C5 = 2.08757232129817482790e-09
    private const val C6 = -1.13596475577881948265e-11

    private fun kernelCos(x: Double, y: Double): Double {
        val ix = hi(x) and 0x7fffffff
        if (ix < 0x3e400000 && x.toInt() == 0) return 1.0
        val z = x * x
        val r = z * (C1 + z * (C2 + z * (C3 + z * (C4 + z * (C5 + z * C6)))))
        if (ix < 0x3FD33333) return 1.0 - (0.5 * z - (z * r - x * y))
        val qx = if (ix > 0x3fe90000) 0.28125 else fromHi(ix - 0x00200000)
        val hz = 0.5 * z - qx
        val a = 1.0 - qx
        return a - (hz - (z * r - x * y))
    }

    private const val INVPIO2 = 6.36619772367581382433e-01
    private const val PIO2_1 = 1.57079632673412561417e+00
    private const val PIO2_1T = 6.07710050650619224932e-11
    private const val PIO2_2 = 6.07710050630396597660e-11
    private const val PIO2_2T = 2.02226624879595063154e-21
    private const val PIO2_3 = 2.02226624871116645580e-21
    private const val PIO2_3T = 8.47842766036889956997e-32
    private val NPIO2_HW = intArrayOf(
        0x3FF921FB, 0x400921FB, 0x4012D97C, 0x401921FB, 0x401F6A7A, 0x4022D97C, 0x4025FDBB, 0x402921FB,
        0x402C463A, 0x402F6A7A, 0x4031475C, 0x4032D97C, 0x40346B9C, 0x4035FDBB, 0x40378FDB, 0x403921FB,
        0x403AB41B, 0x403C463A, 0x403DD85A, 0x403F6A7A, 0x40407E4C, 0x4041475C, 0x4042106C, 0x4042D97C,
        0x4043A28C, 0x40446B9C, 0x404534AC, 0x4045FDBB, 0x4046C6CB, 0x40478FDB, 0x404858EB, 0x404921FB,
    )

    /** `__ieee754_rem_pio2`: x = n * pi/2 + (y[0] + y[1]); returns n. Only the |x| < 2^20 * pi/2 paths. */
    private fun remPio2(x: Double, y: DoubleArray): Int {
        val hx = hi(x)
        val ix = hx and 0x7fffffff
        if (ix <= 0x3fe921fb) {
            y[0] = x
            y[1] = 0.0
            return 0
        }
        if (ix < 0x4002d97c) {
            if (hx > 0) {
                var z = x - PIO2_1
                if (ix != 0x3ff921fb) {
                    y[0] = z - PIO2_1T
                    y[1] = (z - y[0]) - PIO2_1T
                } else {
                    z -= PIO2_2
                    y[0] = z - PIO2_2T
                    y[1] = (z - y[0]) - PIO2_2T
                }
                return 1
            } else {
                var z = x + PIO2_1
                if (ix != 0x3ff921fb) {
                    y[0] = z + PIO2_1T
                    y[1] = (z - y[0]) + PIO2_1T
                } else {
                    z += PIO2_2
                    y[0] = z + PIO2_2T
                    y[1] = (z - y[0]) + PIO2_2T
                }
                return -1
            }
        }
        require(ix <= 0x413921fb) { "argument too large for the reduced fdlibm port" }
        val t0 = kotlin.math.abs(x)
        val n = (t0 * INVPIO2 + 0.5).toInt()
        val fn = n.toDouble()
        var r = t0 - fn * PIO2_1
        var w = fn * PIO2_1T
        if (n < 32 && ix != NPIO2_HW[n - 1]) {
            y[0] = r - w
        } else {
            val j = ix shr 20
            y[0] = r - w
            var i = j - ((hi(y[0]) shr 20) and 0x7ff)
            if (i > 16) {
                var t = r
                w = fn * PIO2_2
                r = t - w
                w = fn * PIO2_2T - ((t - r) - w)
                y[0] = r - w
                i = j - ((hi(y[0]) shr 20) and 0x7ff)
                if (i > 49) {
                    t = r
                    w = fn * PIO2_3
                    r = t - w
                    w = fn * PIO2_3T - ((t - r) - w)
                    y[0] = r - w
                }
            }
        }
        y[1] = (r - y[0]) - w
        if (hx < 0) {
            y[0] = -y[0]
            y[1] = -y[1]
            return -n
        }
        return n
    }

    fun sin(x: Double): Double {
        val ix = hi(x) and 0x7fffffff
        if (ix <= 0x3fe921fb) return kernelSin(x, 0.0, 0)
        if (ix >= 0x7ff00000) return x - x
        val y = DoubleArray(2)
        val n = remPio2(x, y)
        return when (n and 3) {
            0 -> kernelSin(y[0], y[1], 1)
            1 -> kernelCos(y[0], y[1])
            2 -> -kernelSin(y[0], y[1], 1)
            else -> -kernelCos(y[0], y[1])
        }
    }

    fun cos(x: Double): Double {
        val ix = hi(x) and 0x7fffffff
        if (ix <= 0x3fe921fb) return kernelCos(x, 0.0)
        if (ix >= 0x7ff00000) return x - x
        val y = DoubleArray(2)
        val n = remPio2(x, y)
        return when (n and 3) {
            0 -> kernelCos(y[0], y[1])
            1 -> -kernelSin(y[0], y[1], 1)
            2 -> -kernelCos(y[0], y[1])
            else -> kernelSin(y[0], y[1], 1)
        }
    }

    private const val PIO2_HI = 1.57079632679489655800e+00
    private const val PIO2_LO = 6.12323399573676603587e-17
    private const val PIO4_HI = 7.85398163397448278999e-01
    private const val PS0 = 1.66666666666666657415e-01
    private const val PS1 = -3.25565818622400915405e-01
    private const val PS2 = 2.01212532134862925881e-01
    private const val PS3 = -4.00555345006794114027e-02
    private const val PS4 = 7.91534994289814532176e-04
    private const val PS5 = 3.47933107596021167570e-05
    private const val QS1 = -2.40339491173441421878e+00
    private const val QS2 = 2.02094576023350569471e+00
    private const val QS3 = -6.88283971605453293030e-01
    private const val QS4 = 7.70381505559019352791e-02

    fun asin(x: Double): Double {
        val hx = hi(x)
        val ix = hx and 0x7fffffff
        if (ix >= 0x3ff00000) {
            if (((ix - 0x3ff00000) or lo(x)) == 0) return x * PIO2_HI + x * PIO2_LO
            return (x - x) / (x - x)
        }
        if (ix < 0x3fe00000) {
            if (ix < 0x3e400000) {
                if (1.0e300 + x > 1.0) return x
            }
            val t = x * x
            val p = t * (PS0 + t * (PS1 + t * (PS2 + t * (PS3 + t * (PS4 + t * PS5)))))
            val q = 1.0 + t * (QS1 + t * (QS2 + t * (QS3 + t * QS4)))
            return x + x * (p / q)
        }
        var w = 1.0 - kotlin.math.abs(x)
        var t = w * 0.5
        var p = t * (PS0 + t * (PS1 + t * (PS2 + t * (PS3 + t * (PS4 + t * PS5)))))
        var q = 1.0 + t * (QS1 + t * (QS2 + t * (QS3 + t * QS4)))
        val s = sqrt(t)
        if (ix >= 0x3FEF3333) {
            w = p / q
            t = PIO2_HI - (2.0 * (s + s * w) - PIO2_LO)
        } else {
            w = withLowZero(s)
            val c = (t - w * w) / (s + w)
            val r = p / q
            p = 2.0 * s * r - (PIO2_LO - 2.0 * c)
            q = PIO4_HI - 2.0 * w
            t = PIO4_HI - (p - q)
        }
        return if (hx > 0) t else -t
    }
}

/** One hit of [nearestLatLon]: a document and the haversine distance in meters from the query point to its point. */
public data class NearestHit(public val docId: Int, public val distanceMeters: Double)

/**
 * Finds the [n] indexed [LatLonPointField] points in [field] nearest to ([latitude], [longitude]), like
 * Lucene's `LatLonPoint.nearest`: hits are ordered by haversine distance, ties by lower doc id, and a document
 * with several points can appear once per point. Deleted documents are skipped. Distances are
 * [SloppyMath.haversinMeters] of each point's sort key, as Lucene reports them.
 */
public fun IndexSearcher.nearestLatLon(field: String, latitude: Double, longitude: Double, n: Int): List<NearestHit> {
    GeoEncoding.checkLatitude(latitude)
    GeoEncoding.checkLongitude(longitude)
    require(n >= 1) { "n must be at least 1; got $n" }
    fun int(p: ByteArray, o: Int): Int =
        (((p[o].toInt() and 0xFF) shl 24) or ((p[o + 1].toInt() and 0xFF) shl 16) or ((p[o + 2].toInt() and 0xFF) shl 8) or (p[o + 3].toInt() and 0xFF)) xor Int.MIN_VALUE
    val hits = ArrayList<Pair<Int, Double>>()
    for (ctx in leaves) {
        val live = ctx.reader.liveDocs
        ctx.reader.visitPoints(field) { doc, packed ->
            if (live == null || live.get(doc)) {
                val key = SloppyMath.haversinSortKey(latitude, longitude, GeoEncoding.decodeLatitude(int(packed, 0)), GeoEncoding.decodeLongitude(int(packed, 4)))
                hits += (ctx.docBase + doc) to key
            }
        }
    }
    return hits.sortedWith(compareBy<Pair<Int, Double>> { it.second }.thenBy { it.first }).take(n)
        .map { (doc, key) -> NearestHit(doc, SloppyMath.haversinMeters(key)) }
}
