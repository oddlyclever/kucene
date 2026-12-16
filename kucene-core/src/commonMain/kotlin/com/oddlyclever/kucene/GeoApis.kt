package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.NumericUtils
import kotlin.math.abs

/**
 * Base class for spatial geometries in both geographic (`LatLonGeometry`) and cartesian
 * (`XYGeometry`) coordinate spaces, matching Apache Lucene's `org.apache.lucene.geo.Geometry`.
 */
public abstract class Geometry

/**
 * Base class for geographic (`latitude`, `longitude`) geometries compilable into a [Component2D]
 * spatial tree, matching Apache Lucene's `org.apache.lucene.geo.LatLonGeometry`.
 */
public abstract class LatLonGeometry : Geometry() {
    public companion object {
        /** Compiles one or more geographic [geometries] into a single query [Component2D]. */
        public fun create(vararg geometries: LatLonGeometry): Component2D {
            require(geometries.isNotEmpty()) { "geometries must not be empty" }
            val parts = ArrayList<Component2D>(geometries.size)
            for (g in geometries) {
                when (g) {
                    is Polygon -> parts.add(Polygon2D(g))
                    is GeoRectangle -> {
                        if (g.maxLon < g.minLon) {
                            parts.add(Rectangle2D(g.minLon, 180.0, g.minLat, g.maxLat))
                            parts.add(Rectangle2D(-180.0, g.maxLon, g.minLat, g.maxLat))
                        } else {
                            parts.add(Rectangle2D(g.minLon, g.maxLon, g.minLat, g.maxLat))
                        }
                    }
                    is GeoLine -> parts.add(Line2D.fromLatLon(g))
                    is Circle -> parts.add(LatLonCircle2D(g))
                    else -> throw IllegalArgumentException("Unsupported LatLonGeometry: ${g::class.simpleName}")
                }
            }
            return if (parts.size == 1) parts[0] else ComponentList(parts)
        }
    }
}

/** Alias for [GeoLine] matching Apache Lucene's `org.apache.lucene.geo.Line`. */
public typealias Line = GeoLine

/**
 * Base class for cartesian `(x, y)` geometries compilable into a [Component2D] spatial tree,
 * matching Apache Lucene's `org.apache.lucene.geo.XYGeometry`.
 */
public abstract class XYGeometry : Geometry() {
    public companion object {
        /** Compiles one or more cartesian [geometries] into a single query [Component2D]. */
        public fun create(vararg geometries: XYGeometry): Component2D {
            require(geometries.isNotEmpty()) { "geometries must not be empty" }
            val parts = ArrayList<Component2D>(geometries.size)
            for (g in geometries) {
                when (g) {
                    is XYPolygon -> parts.add(Polygon2D(g))
                    is XYRectangle -> parts.add(
                        Rectangle2D(
                            g.minX.toDouble(),
                            g.maxX.toDouble(),
                            g.minY.toDouble(),
                            g.maxY.toDouble(),
                        ),
                    )
                    is XYPoint -> parts.add(Point2D(g.getX().toDouble(), g.getY().toDouble()))
                    is XYLine -> parts.add(Line2D.fromXY(g))
                    is XYCircle -> parts.add(Circle2D(g.getX().toDouble(), g.getY().toDouble(), g.getRadius().toDouble()))
                    else -> throw IllegalArgumentException("Unsupported XYGeometry: ${g::class.simpleName}")
                }
            }
            return if (parts.size == 1) parts[0] else ComponentList(parts)
        }
    }
}

/**
 * Single `(x, y)` cartesian point geometry, matching Apache Lucene's
 * `org.apache.lucene.geo.XYPoint`.
 */
public class XYPoint(
    private val xVal: Float,
    private val yVal: Float,
) : XYGeometry() {
    init {
        XYEncodingUtils.encode(xVal)
        XYEncodingUtils.encode(yVal)
    }

    /** Returns the X coordinate. */
    public fun getX(): Float = xVal

    /** Returns the Y coordinate. */
    public fun getY(): Float = yVal

    override fun equals(other: Any?): Boolean =
        this === other || (other is XYPoint && xVal == other.xVal && yVal == other.yVal)

    override fun hashCode(): Int = 31 * xVal.hashCode() + yVal.hashCode()

    override fun toString(): String = "XYPoint($xVal, $yVal)"
}

/**
 * Cartesian polyline with cached bounding extents, matching Apache Lucene's
 * `org.apache.lucene.geo.XYLine`.
 */
public open class XYLine(
    x: FloatArray,
    y: FloatArray,
) : XYGeometry() {
    private val xs: FloatArray
    private val ys: FloatArray

    /** Minimum X coordinate across all vertices. */
    public val minX: Float

    /** Maximum X coordinate across all vertices. */
    public val maxX: Float

    /** Minimum Y coordinate across all vertices. */
    public val minY: Float

    /** Maximum Y coordinate across all vertices. */
    public val maxY: Float

    init {
        require(x.size == y.size) { "x and y must be equal length" }
        require(x.size >= 2) { "at least 2 line points required" }
        var loX = Float.POSITIVE_INFINITY
        var hiX = Float.NEGATIVE_INFINITY
        var loY = Float.POSITIVE_INFINITY
        var hiY = Float.NEGATIVE_INFINITY
        for (i in x.indices) {
            XYEncodingUtils.encode(x[i])
            XYEncodingUtils.encode(y[i])
            if (x[i] < loX) loX = x[i]
            if (x[i] > hiX) hiX = x[i]
            if (y[i] < loY) loY = y[i]
            if (y[i] > hiY) hiY = y[i]
        }
        xs = x.copyOf()
        ys = y.copyOf()
        minX = loX
        maxX = hiX
        minY = loY
        maxY = hiY
    }

    /** Returns the number of vertices in this polyline. */
    public fun numPoints(): Int = xs.size

    /** Returns the X coordinate at [vertex]. */
    public fun getX(vertex: Int): Float = xs[vertex]

    /** Returns the Y coordinate at [vertex]. */
    public fun getY(vertex: Int): Float = ys[vertex]

    /** Returns a defensive copy of the vertex X coordinates. */
    public fun getX(): FloatArray = xs.copyOf()

    /** Returns a defensive copy of the vertex Y coordinates. */
    public fun getY(): FloatArray = ys.copyOf()

    override fun equals(other: Any?): Boolean =
        this === other || (other is XYLine && xs.contentEquals(other.xs) && ys.contentEquals(other.ys))

    override fun hashCode(): Int = 31 * xs.contentHashCode() + ys.contentHashCode()

    override fun toString(): String = buildString {
        append("XYLine(")
        for (i in xs.indices) {
            append('[').append(xs[i]).append(", ").append(ys[i]).append(']')
        }
        append(')')
    }
}

/**
 * Cartesian circle centered at `(x, y)` with positive finite radius, matching Apache Lucene's
 * `org.apache.lucene.geo.XYCircle`.
 */
public class XYCircle(
    private val xVal: Float,
    private val yVal: Float,
    private val radiusVal: Float,
) : XYGeometry() {
    init {
        XYEncodingUtils.encode(xVal)
        XYEncodingUtils.encode(yVal)
        require(radiusVal.isFinite() && radiusVal > 0f) { "radius must be finite and > 0, got $radiusVal" }
    }

    /** Returns the circle center X coordinate. */
    public fun getX(): Float = xVal

    /** Returns the circle center Y coordinate. */
    public fun getY(): Float = yVal

    /** Returns the positive finite radius. */
    public fun getRadius(): Float = radiusVal

    override fun equals(other: Any?): Boolean =
        this === other || (other is XYCircle && xVal == other.xVal && yVal == other.yVal && radiusVal == other.radiusVal)

    override fun hashCode(): Int {
        var r = xVal.hashCode()
        r = 31 * r + yVal.hashCode()
        r = 31 * r + radiusVal.hashCode()
        return r
    }

    override fun toString(): String = "XYCircle($xVal, $yVal, $radiusVal)"
}

/**
 * Axis-aligned cartesian rectangle, matching Apache Lucene's
 * `org.apache.lucene.geo.XYRectangle`.
 */
public class XYRectangle(
    /** Minimum X extent. */
    public val minX: Float,
    /** Maximum X extent. */
    public val maxX: Float,
    /** Minimum Y extent. */
    public val minY: Float,
    /** Maximum Y extent. */
    public val maxY: Float,
) : XYGeometry() {
    init {
        XYEncodingUtils.encode(minX)
        XYEncodingUtils.encode(maxX)
        XYEncodingUtils.encode(minY)
        XYEncodingUtils.encode(maxY)
        require(minX <= maxX) { "minX must be lower than maxX, got $minX > $maxX" }
        require(minY <= maxY) { "minY must be lower than maxY, got $minY > $maxY" }
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is XYRectangle &&
                minX == other.minX &&
                maxX == other.maxX &&
                minY == other.minY &&
                maxY == other.maxY
            )

    override fun hashCode(): Int {
        var r = minX.hashCode()
        r = 31 * r + maxX.hashCode()
        r = 31 * r + minY.hashCode()
        r = 31 * r + maxY.hashCode()
        return r
    }

    override fun toString(): String = "XYRectangle(x=$minX TO $maxX y=$minY TO $maxY)"

    public companion object {
        /** Returns a bounding [XYRectangle] enclosing the circle centered at `(x, y)` with [radius]. */
        public fun fromPointDistance(x: Float, y: Float, radius: Float): XYRectangle {
            XYEncodingUtils.encode(x)
            XYEncodingUtils.encode(y)
            require(radius.isFinite() && radius > 0f) { "radius must be finite and > 0, got $radius" }
            val r = XYEncoding.nextUp(radius)
            val loX = maxOf(-Float.MAX_VALUE, x - r)
            val hiX = minOf(Float.MAX_VALUE, x + r)
            val loY = maxOf(-Float.MAX_VALUE, y - r)
            val hiY = minOf(Float.MAX_VALUE, y + r)
            return XYRectangle(loX, hiX, loY, hiY)
        }
    }
}

/**
 * Geospatial coordinate validation, Earth constants, distance sort keys, and 2D orientation/line
 * predicates, matching Apache Lucene's `org.apache.lucene.geo.GeoUtils`.
 */
public object GeoUtils {
    /** Minimum valid longitude in degrees (`-180.0`). */
    public const val MIN_LON_INCL: Double = -180.0

    /** Maximum valid longitude in degrees (`180.0`). */
    public const val MAX_LON_INCL: Double = 180.0

    /** Minimum valid latitude in degrees (`-90.0`). */
    public const val MIN_LAT_INCL: Double = -90.0

    /** Maximum valid latitude in degrees (`90.0`). */
    public const val MAX_LAT_INCL: Double = 90.0

    /** Minimum valid longitude in radians. */
    public val MIN_LON_RADIANS: Double = GeoEncoding.toRadians(MIN_LON_INCL)

    /** Minimum valid latitude in radians. */
    public val MIN_LAT_RADIANS: Double = GeoEncoding.toRadians(MIN_LAT_INCL)

    /** Maximum valid longitude in radians. */
    public val MAX_LON_RADIANS: Double = GeoEncoding.toRadians(MAX_LON_INCL)

    /** Maximum valid latitude in radians. */
    public val MAX_LAT_RADIANS: Double = GeoEncoding.toRadians(MAX_LAT_INCL)

    /** Mean Earth radius in meters (`6_371_008.7714`). */
    public const val EARTH_MEAN_RADIUS_METERS: Double = 6_371_008.7714

    /** Orientation / winding order of 3 sequential 2D points. */
    public enum class WindingOrder(private val signVal: Int) {
        /** Clockwise (`-1`). */
        CW(-1),

        /** Collinear (`0`). */
        COLLINEAR(0),

        /** Counter-clockwise (`+1`). */
        CCW(1),
        ;

        /** Numeric orientation sign (`-1`, `0`, or `+1`). */
        public fun sign(): Int = signVal

        public companion object {
            /** Resolves the [WindingOrder] corresponding to signed [sign] (`-1`, `0`, or `1`). */
            public fun fromSign(sign: Int): WindingOrder = when (sign) {
                -1 -> CW
                0 -> COLLINEAR
                1 -> CCW
                else -> throw IllegalArgumentException("Invalid WindingOrder sign: $sign")
            }
        }
    }

    /** Validates [latitude] lies in `[-90.0, 90.0]`. */
    public fun checkLatitude(latitude: Double) {
        GeoEncoding.checkLatitude(latitude)
    }

    /** Validates [longitude] lies in `[-180.0, 180.0]`. */
    public fun checkLongitude(longitude: Double) {
        GeoEncoding.checkLongitude(longitude)
    }

    /** Binary-searches the monotone [SloppyMath.haversinSortKey] corresponding to [radius] meters. */
    public fun distanceQuerySortKey(radius: Double): Double {
        if (radius >= SloppyMath.haversinMeters(Double.MAX_VALUE)) {
            return SloppyMath.haversinMeters(Double.MAX_VALUE)
        }
        var lo = 0L
        var hi = Double.MAX_VALUE.toRawBits()
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val sortKey = Double.fromBits(mid)
            val midRadius = SloppyMath.haversinMeters(sortKey)
            if (midRadius == radius) return sortKey
            if (midRadius > radius) hi = mid - 1L else lo = mid + 1L
        }
        return Double.fromBits(lo)
    }

    /** Computes the spatial relation between a non-dateline box and a distance query. */
    public fun relate(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        lat: Double,
        lon: Double,
        distanceSortKey: Double,
        axisLat: Double,
    ): ShapeDocValuesRelation {
        require(minLon <= maxLon) { "Box crosses the dateline" }
        if ((lon < minLon || lon > maxLon) &&
            (axisLat + GeoRectangle.AXISLAT_ERROR < minLat || axisLat - GeoRectangle.AXISLAT_ERROR > maxLat)
        ) {
            if (SloppyMath.haversinSortKey(lat, lon, minLat, minLon) > distanceSortKey &&
                SloppyMath.haversinSortKey(lat, lon, minLat, maxLon) > distanceSortKey &&
                SloppyMath.haversinSortKey(lat, lon, maxLat, minLon) > distanceSortKey &&
                SloppyMath.haversinSortKey(lat, lon, maxLat, maxLon) > distanceSortKey
            ) {
                return ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
            }
        }
        if (within90LonDegrees(lon, minLon, maxLon) &&
            SloppyMath.haversinSortKey(lat, lon, minLat, minLon) <= distanceSortKey &&
            SloppyMath.haversinSortKey(lat, lon, minLat, maxLon) <= distanceSortKey &&
            SloppyMath.haversinSortKey(lat, lon, maxLat, minLon) <= distanceSortKey &&
            SloppyMath.haversinSortKey(lat, lon, maxLat, maxLon) <= distanceSortKey
        ) {
            return ShapeDocValuesRelation.CELL_INSIDE_QUERY
        }
        return ShapeDocValuesRelation.CELL_CROSSES_QUERY
    }

    private fun within90LonDegrees(lonVal: Double, minLon: Double, maxLon: Double): Boolean {
        var lon = lonVal
        if (maxLon <= lon - 180.0) {
            lon -= 360.0
        } else if (minLon >= lon + 180.0) {
            lon += 360.0
        }
        return maxLon - lon < 90.0 && lon - minLon < 90.0
    }

    /** Returns `1` if `(a,b,c)` turns CCW, `-1` if CW, `0` if collinear. */
    public fun orient(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double): Int =
        Geo2D.orient(ax, ay, bx, by, cx, cy)

    /** Returns `true` if segment `(a1,b1)` properly crosses `(a2,b2)`. */
    public fun lineCrossesLine(
        a1x: Double, a1y: Double, b1x: Double, b1y: Double,
        a2x: Double, a2y: Double, b2x: Double, b2y: Double,
    ): Boolean = Geo2D.lineCrossesLine(a1x, a1y, b1x, b1y, a2x, a2y, b2x, b2y)

    /** Returns `true` if all four endpoints `(a1,b1,a2,b2)` are collinear. */
    public fun lineOverlapLine(
        a1x: Double, a1y: Double, b1x: Double, b1y: Double,
        a2x: Double, a2y: Double, b2x: Double, b2y: Double,
    ): Boolean =
        orient(a2x, a2y, b2x, b2y, a1x, a1y) == 0 &&
            orient(a2x, a2y, b2x, b2y, b1x, b1y) == 0 &&
            orient(a1x, a1y, b1x, b1y, a2x, a2y) == 0 &&
            orient(a1x, a1y, b1x, b1y, b2x, b2y) == 0

    /** Returns `true` if segments `(a1,b1)` and `(a2,b2)` intersect including boundary contacts. */
    public fun lineCrossesLineWithBoundary(
        a1x: Double, a1y: Double, b1x: Double, b1y: Double,
        a2x: Double, a2y: Double, b2x: Double, b2y: Double,
    ): Boolean = Geo2D.lineCrossesLineWithBoundary(a1x, a1y, b1x, b1y, a2x, a2y, b2x, b2y)
}

/**
 * Geographic 32-bit quantization and quantized predicate helpers, matching Apache Lucene's
 * `org.apache.lucene.geo.GeoEncodingUtils`.
 */
public object GeoEncodingUtils {
    /** Number of bits per quantized coordinate (`32`). */
    public const val BITS: Short = 32

    /** Minimum encoded longitude (`encodeLongitude(-180.0)`). */
    public val MIN_LON_ENCODED: Int = encodeLongitude(GeoUtils.MIN_LON_INCL)

    /** Maximum encoded longitude (`encodeLongitude(180.0)`). */
    public val MAX_LON_ENCODED: Int = encodeLongitude(GeoUtils.MAX_LON_INCL)

    /** Quantizes [latitude] downward toward `-90.0`. */
    public fun encodeLatitude(latitude: Double): Int = GeoEncoding.encodeLatitude(latitude)

    /** Quantizes [latitude] upward toward `+90.0`. */
    public fun encodeLatitudeCeil(latitude: Double): Int = GeoEncoding.encodeLatitudeCeil(latitude)

    /** Quantizes [longitude] downward toward `-180.0`. */
    public fun encodeLongitude(longitude: Double): Int = GeoEncoding.encodeLongitude(longitude)

    /** Quantizes [longitude] upward toward `+180.0`. */
    public fun encodeLongitudeCeil(longitude: Double): Int = GeoEncoding.encodeLongitudeCeil(longitude)

    /** Decodes quantized integer [encoded] back to latitude degrees. */
    public fun decodeLatitude(encoded: Int): Double = GeoEncoding.decodeLatitude(encoded)

    /** Decodes big-endian 4-byte sortable latitude from [src] starting at [offset]. */
    public fun decodeLatitude(src: ByteArray, offset: Int): Double =
        decodeLatitude(NumericUtils.sortableBytesToInt(src, offset))

    /** Decodes quantized integer [encoded] back to longitude degrees. */
    public fun decodeLongitude(encoded: Int): Double = GeoEncoding.decodeLongitude(encoded)

    /** Decodes big-endian 4-byte sortable longitude from [src] starting at [offset]. */
    public fun decodeLongitude(src: ByteArray, offset: Int): Double =
        decodeLongitude(NumericUtils.sortableBytesToInt(src, offset))

    /** Compiled distance predicate operating on quantized `(lat, lon)` integers. */
    public class DistancePredicate internal constructor(
        private val lat: Double,
        private val lon: Double,
        private val distanceKey: Double,
    ) {
        /** Returns `true` if quantized point `(encodedLat, encodedLon)` lies within radius. */
        public fun test(encodedLat: Int, encodedLon: Int): Boolean =
            SloppyMath.haversinSortKey(
                decodeLatitude(encodedLat),
                decodeLongitude(encodedLon),
                lat,
                lon,
            ) <= distanceKey
    }

    /** Compiled polygon/component predicate operating on quantized `(lat, lon)` integers. */
    public class Component2DPredicate internal constructor(
        private val tree: Component2D,
    ) {
        /** Returns `true` if quantized point `(encodedLat, encodedLon)` is inside [tree]. */
        public fun test(encodedLat: Int, encodedLon: Int): Boolean =
            tree.contains(decodeLongitude(encodedLon), decodeLatitude(encodedLat))
    }

    /** Creates a [DistancePredicate] for radius [radiusMeters] around `(latitude, longitude)`. */
    public fun createDistancePredicate(
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
    ): DistancePredicate = DistancePredicate(
        latitude,
        longitude,
        GeoUtils.distanceQuerySortKey(radiusMeters),
    )

    /** Creates a [Component2DPredicate] backed by compiled geometry [tree]. */
    public fun createComponentPredicate(tree: Component2D): Component2DPredicate =
        Component2DPredicate(tree)
}

/**
 * Cartesian coordinate encoding helpers, matching Apache Lucene's
 * `org.apache.lucene.geo.XYEncodingUtils`.
 */
public object XYEncodingUtils {
    /** Minimum representable finite cartesian coordinate (`-Float.MAX_VALUE`). */
    public val MIN_VAL_INCL: Double = -Float.MAX_VALUE.toDouble()

    /** Maximum representable finite cartesian coordinate (`Float.MAX_VALUE`). */
    public val MAX_VAL_INCL: Double = Float.MAX_VALUE.toDouble()

    /** Encodes finite float [x] as a sortable 32-bit integer. */
    public fun encode(x: Float): Int = XYEncoding.encode(x)

    /** Decodes sortable 32-bit integer [encoded] back to `Float`. */
    public fun decode(encoded: Int): Float = XYEncoding.decode(encoded)

    /** Decodes 4-byte sortable cartesian value from [src] at [offset]. */
    public fun decode(src: ByteArray, offset: Int): Float =
        decode(NumericUtils.sortableBytesToInt(src, offset))

    /** Converts [f] to a `DoubleArray` element-for-element. */
    public fun floatArrayToDoubleArray(f: FloatArray): DoubleArray =
        DoubleArray(f.size) { f[it].toDouble() }
}

internal class Line2D(
    private val xs: DoubleArray,
    private val ys: DoubleArray,
) : Component2D() {
    override val minX: Double = xs.min()
    override val maxX: Double = xs.max()
    override val minY: Double = ys.min()
    override val maxY: Double = ys.max()

    override fun relate(minX: Double, maxX: Double, minY: Double, maxY: Double): ShapeDocValuesRelation {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) {
            return ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
        }
        var allInside = true
        for (i in xs.indices) {
            if (!Geo2D.containsPoint(xs[i], ys[i], minX, maxX, minY, maxY)) {
                allInside = false
                break
            }
        }
        if (allInside) return ShapeDocValuesRelation.CELL_CROSSES_QUERY
        return if (intersectsBoxEdges(minX, maxX, minY, maxY)) {
            ShapeDocValuesRelation.CELL_CROSSES_QUERY
        } else {
            ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
        }
    }

    private fun intersectsBoxEdges(minX: Double, maxX: Double, minY: Double, maxY: Double): Boolean {
        for (i in 0 until xs.lastIndex) {
            if (Geo2D.containsPoint(xs[i], ys[i], minX, maxX, minY, maxY) ||
                Geo2D.containsPoint(xs[i + 1], ys[i + 1], minX, maxX, minY, maxY) ||
                Geo2D.lineCrossesLineWithBoundary(xs[i], ys[i], xs[i + 1], ys[i + 1], minX, minY, maxX, minY) ||
                Geo2D.lineCrossesLineWithBoundary(xs[i], ys[i], xs[i + 1], ys[i + 1], maxX, minY, maxX, maxY) ||
                Geo2D.lineCrossesLineWithBoundary(xs[i], ys[i], xs[i + 1], ys[i + 1], maxX, maxY, minX, maxY) ||
                Geo2D.lineCrossesLineWithBoundary(xs[i], ys[i], xs[i + 1], ys[i + 1], minX, maxY, minX, minY)
            ) {
                return true
            }
        }
        return false
    }

    override fun contains(x: Double, y: Double): Boolean {
        if (!Geo2D.containsPoint(x, y, minX, maxX, minY, maxY)) return false
        for (i in 0 until xs.lastIndex) {
            val x1 = xs[i]
            val y1 = ys[i]
            val x2 = xs[i + 1]
            val y2 = ys[i + 1]
            if (x >= minOf(x1, x2) && x <= maxOf(x1, x2) &&
                y >= minOf(y1, y2) && y <= maxOf(y1, y2) &&
                Geo2D.orient(x1, y1, x2, y2, x, y) == 0
            ) {
                return true
            }
        }
        return false
    }

    override fun intersectsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        for (i in 0 until xs.lastIndex) {
            if (Geo2D.lineCrossesLineWithBoundary(xs[i], ys[i], xs[i + 1], ys[i + 1], aX, aY, bX, bY)) {
                return true
            }
        }
        return false
    }

    override fun intersectsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        for (i in 0 until xs.lastIndex) {
            if (Geo2D.pointInTriangle(minX, maxX, minY, maxY, xs[i], ys[i], aX, aY, bX, bY, cX, cY) ||
                Geo2D.lineCrossesLineWithBoundary(xs[i], ys[i], xs[i + 1], ys[i + 1], aX, aY, bX, bY) ||
                Geo2D.lineCrossesLineWithBoundary(xs[i], ys[i], xs[i + 1], ys[i + 1], bX, bY, cX, cY) ||
                Geo2D.lineCrossesLineWithBoundary(xs[i], ys[i], xs[i + 1], ys[i + 1], cX, cY, aX, aY)
            ) {
                return true
            }
        }
        return Geo2D.pointInTriangle(minX, maxX, minY, maxY, xs.last(), ys.last(), aX, aY, bX, bY, cX, cY)
    }

    override fun containsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double): Boolean = false

    override fun containsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean = false

    override fun withinPoint(x: Double, y: Double): WithinRelation =
        if (contains(x, y)) WithinRelation.NotWithin else WithinRelation.Disjoint

    override fun withinLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double): WithinRelation =
        if (ab && intersectsLine(minX, maxX, minY, maxY, aX, aY, bX, bY)) WithinRelation.NotWithin else WithinRelation.Disjoint

    override fun withinTriangle(
        minX: Double, maxX: Double, minY: Double, maxY: Double,
        aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double, bc: Boolean, cX: Double, cY: Double, ca: Boolean,
    ): WithinRelation =
        if (intersectsTriangle(minX, maxX, minY, maxY, aX, aY, bX, bY, cX, cY)) WithinRelation.Candidate else WithinRelation.Disjoint

    companion object {
        fun fromLatLon(line: GeoLine): Line2D = Line2D(line.getLons(), line.getLats())
        fun fromXY(line: XYLine): Line2D = Line2D(
            XYEncodingUtils.floatArrayToDoubleArray(line.getX()),
            XYEncodingUtils.floatArrayToDoubleArray(line.getY()),
        )
    }
}

internal class Circle2D(
    private val cx: Double,
    private val cy: Double,
    private val radius: Double,
) : Component2D() {
    private val rSq: Double = radius * radius
    override val minX: Double = cx - radius
    override val maxX: Double = cx + radius
    override val minY: Double = cy - radius
    override val maxY: Double = cy + radius

    private fun closestDistSq(minX: Double, maxX: Double, minY: Double, maxY: Double): Double {
        val dx = when {
            cx < minX -> minX - cx
            cx > maxX -> cx - maxX
            else -> 0.0
        }
        val dy = when {
            cy < minY -> minY - cy
            cy > maxY -> cy - maxY
            else -> 0.0
        }
        return dx * dx + dy * dy
    }

    private fun farthestDistSq(minX: Double, maxX: Double, minY: Double, maxY: Double): Double {
        val dx = maxOf(abs(cx - minX), abs(cx - maxX))
        val dy = maxOf(abs(cy - minY), abs(cy - maxY))
        return dx * dx + dy * dy
    }

    override fun relate(minX: Double, maxX: Double, minY: Double, maxY: Double): ShapeDocValuesRelation {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY) ||
            closestDistSq(minX, maxX, minY, maxY) > rSq
        ) {
            return ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
        }
        if (farthestDistSq(minX, maxX, minY, maxY) <= rSq) {
            return ShapeDocValuesRelation.CELL_INSIDE_QUERY
        }
        return ShapeDocValuesRelation.CELL_CROSSES_QUERY
    }

    override fun contains(x: Double, y: Double): Boolean {
        val dx = x - cx
        val dy = y - cy
        return dx * dx + dy * dy <= rSq
    }

    private fun segmentIntersectsCircle(aX: Double, aY: Double, bX: Double, bY: Double): Boolean {
        if (contains(aX, aY) || contains(bX, bY)) return true
        val abX = bX - aX
        val abY = bY - aY
        val lenSq = abX * abX + abY * abY
        if (lenSq == 0.0) return false
        val t = (((cx - aX) * abX + (cy - aY) * abY) / lenSq).coerceIn(0.0, 1.0)
        val projX = aX + t * abX
        val projY = aY + t * abY
        return contains(projX, projY)
    }

    override fun intersectsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        return segmentIntersectsCircle(aX, aY, bX, bY)
    }

    override fun intersectsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        return segmentIntersectsCircle(aX, aY, bX, bY) ||
            segmentIntersectsCircle(bX, bY, cX, cY) ||
            segmentIntersectsCircle(cX, cY, aX, aY) ||
            Geo2D.pointInTriangle(minX, maxX, minY, maxY, cx, cy, aX, aY, bX, bY, cX, cY)
    }

    override fun containsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double): Boolean =
        contains(aX, aY) && contains(bX, bY)

    override fun containsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean =
        contains(aX, aY) && contains(bX, bY) && contains(cX, cY)

    override fun withinPoint(x: Double, y: Double): WithinRelation =
        if (contains(x, y)) WithinRelation.NotWithin else WithinRelation.Disjoint

    override fun withinLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double): WithinRelation =
        if (ab && segmentIntersectsCircle(aX, aY, bX, bY)) WithinRelation.NotWithin else WithinRelation.Disjoint

    override fun withinTriangle(
        minX: Double, maxX: Double, minY: Double, maxY: Double,
        aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double, bc: Boolean, cX: Double, cY: Double, ca: Boolean,
    ): WithinRelation =
        if (intersectsTriangle(minX, maxX, minY, maxY, aX, aY, bX, bY, cX, cY)) WithinRelation.Candidate else WithinRelation.Disjoint
}

internal class LatLonCircle2D(
    circle: Circle,
) : Component2D() {
    private val lat: Double = circle.getLat()
    private val lon: Double = circle.getLon()
    private val distanceSortKey: Double = GeoUtils.distanceQuerySortKey(circle.getRadius())
    private val axisLatValue: Double = GeoRectangle.axisLat(lat, circle.getRadius())
    private val bbox: GeoRectangle = GeoRectangle.fromPointDistance(lat, lon, circle.getRadius())

    override val minX: Double = if (bbox.crossesDateline()) -180.0 else bbox.minLon
    override val maxX: Double = if (bbox.crossesDateline()) 180.0 else bbox.maxLon
    override val minY: Double = bbox.minLat
    override val maxY: Double = bbox.maxLat

    override fun relate(minX: Double, maxX: Double, minY: Double, maxY: Double): ShapeDocValuesRelation {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) {
            return ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
        }
        return GeoUtils.relate(minY, maxY, minX, maxX, lat, lon, distanceSortKey, axisLatValue)
    }

    override fun contains(x: Double, y: Double): Boolean =
        SloppyMath.haversinSortKey(lat, lon, y, x) <= distanceSortKey

    override fun intersectsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        return contains(aX, aY) || contains(bX, bY) || contains((aX + bX) * 0.5, (aY + bY) * 0.5)
    }

    override fun intersectsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean {
        if (Geo2D.disjoint(this.minX, this.maxX, this.minY, this.maxY, minX, maxX, minY, maxY)) return false
        return contains(aX, aY) || contains(bX, bY) || contains(cX, cY) ||
            Geo2D.pointInTriangle(minX, maxX, minY, maxY, lon, lat, aX, aY, bX, bY, cX, cY)
    }

    override fun containsLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double): Boolean =
        contains(aX, aY) && contains(bX, bY)

    override fun containsTriangle(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, bX: Double, bY: Double, cX: Double, cY: Double): Boolean =
        contains(aX, aY) && contains(bX, bY) && contains(cX, cY)

    override fun withinPoint(x: Double, y: Double): WithinRelation =
        if (contains(x, y)) WithinRelation.NotWithin else WithinRelation.Disjoint

    override fun withinLine(minX: Double, maxX: Double, minY: Double, maxY: Double, aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double): WithinRelation =
        if (ab && intersectsLine(minX, maxX, minY, maxY, aX, aY, bX, bY)) WithinRelation.NotWithin else WithinRelation.Disjoint

    override fun withinTriangle(
        minX: Double, maxX: Double, minY: Double, maxY: Double,
        aX: Double, aY: Double, ab: Boolean, bX: Double, bY: Double, bc: Boolean, cX: Double, cY: Double, ca: Boolean,
    ): WithinRelation =
        if (intersectsTriangle(minX, maxX, minY, maxY, aX, aY, bX, bY, cX, cY)) WithinRelation.Candidate else WithinRelation.Disjoint
}
