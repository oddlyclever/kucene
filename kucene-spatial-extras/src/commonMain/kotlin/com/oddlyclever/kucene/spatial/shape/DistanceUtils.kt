package com.oddlyclever.kucene.spatial.shape

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Angular, geodesic, and planar distance constants and conversions matching Spatial4j's
 * `DistanceUtils`.
 */
public object DistanceUtils {
    /** Mean radius of Earth in kilometers (IUGG). */
    public const val EARTH_MEAN_RADIUS_KM: Double = 6371.0087714

    /** Mean circumference of Earth in kilometers. */
    public const val EARTH_EQUATORIAL_RADIUS_KM: Double = 6378.137

    /** Degrees per radian (`180 / PI`). */
    public const val RADIANS_TO_DEGREES: Double = 180.0 / PI

    /** Radians per degree (`PI / 180`). */
    public const val DEGREES_TO_RADIANS: Double = PI / 180.0

    /** Converts [degrees] to radians. */
    public fun toRadians(degrees: Double): Double = degrees * DEGREES_TO_RADIANS

    /** Converts [radians] to degrees. */
    public fun toDegrees(radians: Double): Double = radians * RADIANS_TO_DEGREES

    /** Converts an angular [radians] arc to surface distance given [radius]. */
    public fun radians2Dist(radians: Double, radius: Double): Double = radians * radius

    /** Converts surface [dist] on a sphere of [radius] to radians. */
    public fun dist2Radians(dist: Double, radius: Double): Double = dist / radius

    /** Converts [degrees] arc on a sphere of [radius] to surface distance. */
    public fun degrees2Dist(degrees: Double, radius: Double): Double = toRadians(degrees) * radius

    /** Converts surface [dist] on a sphere of [radius] to degrees. */
    public fun dist2Degrees(dist: Double, radius: Double): Double = toDegrees(dist / radius)

    /** Normalizes longitude [lon] in degrees into `[-180, 180]`. */
    public fun normLonDEG(lon: Double): Double {
        if (lon in -180.0..180.0) return lon
        var off = (lon + 180.0) % 360.0
        if (off < 0.0) {
            off += 360.0
        } else if (off == 0.0 && lon > 0.0) {
            return 180.0
        }
        return off - 180.0
    }

    /** Normalizes latitude [lat] in degrees by clamping/folding into `[-90, 90]`. */
    public fun normLatDEG(lat: Double): Double {
        if (lat in -90.0..90.0) return lat
        var off = abs((lat + 90.0) % 360.0)
        if (off > 180.0) off = 360.0 - off
        return off - 90.0
    }

    /** Haversine great-circle distance in radians between points specified in radians. */
    public fun distHaversineRAD(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (lat1 == lat2 && lon1 == lon2) return 0.0
        val hsinX = sin((lon1 - lon2) * 0.5)
        val hsinY = sin((lat1 - lat2) * 0.5)
        val h = hsinY * hsinY + (cos(lat1) * cos(lat2) * hsinX * hsinX)
        val clamped = if (h > 1.0) 1.0 else h
        return 2.0 * atan2(sqrt(clamped), sqrt(1.0 - clamped))
    }

    /** Spherical Vincenty distance in radians (numerically stable near antipodes). */
    public fun distVincentyRAD(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (lat1 == lat2 && lon1 == lon2) return 0.0
        val cosLat1 = cos(lat1)
        val cosLat2 = cos(lat2)
        val sinLat1 = sin(lat1)
        val sinLat2 = sin(lat2)
        val dLon = lon2 - lon1
        val cosDLon = cos(dLon)
        val sinDLon = sin(dLon)

        val t1 = cosLat2 * sinDLon
        val t2 = cosLat1 * sinLat2 - sinLat1 * cosLat2 * cosDLon
        val num = sqrt(t1 * t1 + t2 * t2)
        val den = sinLat1 * sinLat2 + cosLat1 * cosLat2 * cosDLon
        return atan2(num, den)
    }

    /** Spherical law-of-cosines distance in radians between points specified in radians. */
    public fun distLawOfCosinesRAD(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (lat1 == lat2 && lon1 == lon2) return 0.0
        val cosVal = sin(lat1) * sin(lat2) + cos(lat1) * cos(lat2) * cos(lon2 - lon1)
        return acos(cosVal.coerceIn(-1.0, 1.0))
    }

    /** Shifts `(lat1, lon1)` in radians by angular [distance] (radians) along [bearingRAD] (radians from North). */
    public fun pointOnBearingRAD(
        lat1: Double,
        lon1: Double,
        distance: Double,
        bearingRAD: Double,
    ): Pair<Double, Double> {
        if (distance == 0.0) return lat1 to lon1
        val sinLat1 = sin(lat1)
        val cosLat1 = cos(lat1)
        val cosDist = cos(distance)
        val sinDist = sin(distance)

        val lat2 = asin((sinLat1 * cosDist + cosLat1 * sinDist * cos(bearingRAD)).coerceIn(-1.0, 1.0))
        val lon2 = lon1 + atan2(
            sin(bearingRAD) * sinDist * cosLat1,
            cosDist - sinLat1 * sin(lat2),
        )
        return lat2 to lon2
    }

    /** Computes the spherical bounding box in degrees for a circle centered at `(latRAD, lonRAD)` with radius [distRAD]. */
    public fun calcBoxByDistFromPtRAD(
        latRAD: Double,
        lonRAD: Double,
        distRAD: Double,
        ctx: SpatialContext,
        reuse: Rectangle? = null,
    ): Rectangle {
        val minY: Double
        val maxY: Double
        val minX: Double
        val maxX: Double

        if (distRAD <= 0.0) {
            val lon = toDegrees(lonRAD)
            val lat = toDegrees(latRAD)
            return reuse?.also { it.reset(lon, lon, lat, lat) }
                ?: ctx.getShapeFactory().rect(lon, lon, lat, lat)
        }

        if (distRAD >= PI) {
            return reuse?.also { it.reset(-180.0, 180.0, -90.0, 90.0) }
                ?: ctx.getShapeFactory().rect(-180.0, 180.0, -90.0, 90.0)
        }

        val latMax = latRAD + distRAD
        val latMin = latRAD - distRAD
        val halfPi = PI * 0.5

        if (latMin > -halfPi && latMax < halfPi) {
            val lonDelta = asin((sin(distRAD) / cos(latRAD)).coerceIn(-1.0, 1.0))
            val lonMin = lonRAD - lonDelta
            val lonMax = lonRAD + lonDelta
            if (lonMax - lonMin >= 2.0 * PI) {
                minX = -180.0
                maxX = 180.0
            } else {
                minX = normLonDEG(toDegrees(lonMin))
                maxX = normLonDEG(toDegrees(lonMax))
            }
            minY = toDegrees(latMin)
            maxY = toDegrees(latMax)
        } else {
            minY = if (latMin <= -halfPi) -90.0 else toDegrees(latMin)
            maxY = if (latMax >= halfPi) 90.0 else toDegrees(latMax)
            minX = -180.0
            maxX = 180.0
        }

        return reuse?.also { it.reset(minX, maxX, minY, maxY) }
            ?: ctx.getShapeFactory().rect(minX, maxX, minY, maxY)
    }

    /** Computes the horizontal longitudinal delta (in degrees) of the lat/lon box around [latRAD] for angular radius [distRAD]. */
    public fun calcLonDegreesAtLat(latRAD: Double, distRAD: Double): Double {
        if (distRAD >= PI * 0.5) return 360.0
        val cosLat = cos(latRAD)
        if (cosLat <= 0.0) return 360.0
        val ratio = sin(distRAD) / cosLat
        return if (ratio >= 1.0) 180.0 else toDegrees(asin(ratio))
    }

    /** Approximate surface area of a geodetic rectangle in square degrees matching Spatial4j. */
    public fun areaGeoDEG(rect: Rectangle): Double {
        val lat1 = toRadians(rect.getMinY())
        val lat2 = toRadians(rect.getMaxY())
        return abs(sin(lat1) - sin(lat2)) * (rect.getWidth() * DEGREES_TO_RADIANS) *
            RADIANS_TO_DEGREES * RADIANS_TO_DEGREES
    }

    /** Euclidean distance between two 2D points. */
    public fun distEuclidean(x1: Double, y1: Double, x2: Double, y2: Double): Double =
        sqrt(distSquaredCartesian(x1, y1, x2, y2))

    /** Squared Euclidean distance between two 2D points. */
    public fun distSquaredCartesian(x1: Double, y1: Double, x2: Double, y2: Double): Double {
        val dx = x2 - x1
        val dy = y2 - y1
        return dx * dx + dy * dy
    }
}

/** Strategy interface for computing point-to-point distances, bounding boxes, and area in [SpatialContext]. */
public interface DistanceCalculator {
    /** Distance from [from] to `(toX, toY)`. */
    public fun distance(from: Point, toX: Double, toY: Double): Double

    /** Distance between [from] and [to]. */
    public fun distance(from: Point, to: Point): Double = distance(from, to.getX(), to.getY())

    /** True if `(toX, toY)` is within [distance] of [from]. */
    public fun within(from: Point, toX: Double, toY: Double, distance: Double): Boolean =
        distance(from, toX, toY) <= distance

    /** Computes a point at [distance] along [bearingDEG] (clockwise from North) starting from [from]. */
    public fun pointOnBearing(
        from: Point,
        distance: Double,
        bearingDEG: Double,
        ctx: SpatialContext,
        reuse: Point? = null,
    ): Point

    /** Computes a bounding rectangle enclosing a circle of radius [distance] centered at [from]. */
    public fun calcBoxByDistFromPt(
        from: Point,
        distance: Double,
        ctx: SpatialContext,
        reuse: Rectangle? = null,
    ): Rectangle

    /** Returns the latitude/Y offset along the vertical axis for [from] at [distance]. */
    public fun calcBoxByDistFromPt_yHorizAxisDEG(from: Point, distance: Double, ctx: SpatialContext): Double

    /** Computes the surface area of [rect]. */
    public fun area(rect: Rectangle): Double

    /** Computes the surface area of [circle]. */
    public fun area(circle: Circle): Double
}

/** Abstract sphere-based [DistanceCalculator] operating in decimal degrees. */
public abstract class AbstractSphereDistCalc : DistanceCalculator {
    protected abstract fun distanceRadians(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double

    override fun distance(from: Point, toX: Double, toY: Double): Double {
        val lat1 = DistanceUtils.toRadians(from.getY())
        val lon1 = DistanceUtils.toRadians(from.getX())
        val lat2 = DistanceUtils.toRadians(toY)
        val lon2 = DistanceUtils.toRadians(toX)
        return DistanceUtils.toDegrees(distanceRadians(lat1, lon1, lat2, lon2))
    }

    override fun pointOnBearing(
        from: Point,
        distance: Double,
        bearingDEG: Double,
        ctx: SpatialContext,
        reuse: Point?,
    ): Point {
        if (distance == 0.0) {
            return reuse?.also { it.reset(from.getX(), from.getY()) }
                ?: ctx.getShapeFactory().pointXY(from.getX(), from.getY())
        }
        val (lat2, lon2) = DistanceUtils.pointOnBearingRAD(
            DistanceUtils.toRadians(from.getY()),
            DistanceUtils.toRadians(from.getX()),
            DistanceUtils.toRadians(distance),
            DistanceUtils.toRadians(bearingDEG),
        )
        val x = DistanceUtils.normLonDEG(DistanceUtils.toDegrees(lon2))
        val y = DistanceUtils.normLatDEG(DistanceUtils.toDegrees(lat2))
        return reuse?.also { it.reset(x, y) } ?: ctx.getShapeFactory().pointXY(x, y)
    }

    override fun calcBoxByDistFromPt(
        from: Point,
        distance: Double,
        ctx: SpatialContext,
        reuse: Rectangle?,
    ): Rectangle = DistanceUtils.calcBoxByDistFromPtRAD(
        DistanceUtils.toRadians(from.getY()),
        DistanceUtils.toRadians(from.getX()),
        DistanceUtils.toRadians(distance),
        ctx,
        reuse,
    )

    override fun calcBoxByDistFromPt_yHorizAxisDEG(
        from: Point,
        distance: Double,
        ctx: SpatialContext,
    ): Double {
        val y = from.getY()
        if (distance == 0.0) return y
        return max(-90.0, min(90.0, y))
    }

    override fun area(rect: Rectangle): Double = DistanceUtils.areaGeoDEG(rect)

    override fun area(circle: Circle): Double {
        val rad = DistanceUtils.toRadians(circle.getRadius()).coerceIn(0.0, PI)
        val steradians = 2.0 * PI * (1.0 - cos(rad))
        return steradians * DistanceUtils.RADIANS_TO_DEGREES * DistanceUtils.RADIANS_TO_DEGREES
    }

    override fun equals(other: Any?): Boolean = other != null && this::class == other::class
    override fun hashCode(): Int = this::class.hashCode()
}

/** Haversine great-circle sphere calculator matching Spatial4j's `GeodesicSphereDistCalc.Haversine`. */
public class HaversineDistCalc : AbstractSphereDistCalc() {
    override fun distanceRadians(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        DistanceUtils.distHaversineRAD(lat1, lon1, lat2, lon2)
}

/** Vincenty great-circle sphere calculator matching Spatial4j's `GeodesicSphereDistCalc.Vincenty`. */
public class VincentyDistCalc : AbstractSphereDistCalc() {
    override fun distanceRadians(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        DistanceUtils.distVincentyRAD(lat1, lon1, lat2, lon2)
}

/** 2D Euclidean Cartesian distance calculator matching Spatial4j's `CartesianDistCalc`. */
public class CartesianDistCalc(public val squared: Boolean = false) : DistanceCalculator {
    override fun distance(from: Point, toX: Double, toY: Double): Double {
        val d2 = DistanceUtils.distSquaredCartesian(from.getX(), from.getY(), toX, toY)
        return if (squared) d2 else sqrt(d2)
    }

    override fun within(from: Point, toX: Double, toY: Double, distance: Double): Boolean {
        val d2 = DistanceUtils.distSquaredCartesian(from.getX(), from.getY(), toX, toY)
        val threshold = if (squared) distance else distance * distance
        return d2 <= threshold
    }

    override fun pointOnBearing(
        from: Point,
        distance: Double,
        bearingDEG: Double,
        ctx: SpatialContext,
        reuse: Point?,
    ): Point {
        if (distance == 0.0) {
            return reuse?.also { it.reset(from.getX(), from.getY()) }
                ?: ctx.getShapeFactory().pointXY(from.getX(), from.getY())
        }
        val rad = DistanceUtils.toRadians(bearingDEG)
        val x = from.getX() + sin(rad) * distance
        val y = from.getY() + cos(rad) * distance
        return reuse?.also { it.reset(x, y) } ?: ctx.getShapeFactory().pointXY(x, y)
    }

    override fun calcBoxByDistFromPt(
        from: Point,
        distance: Double,
        ctx: SpatialContext,
        reuse: Rectangle?,
    ): Rectangle {
        val world = ctx.getWorldBounds()
        val minX = max(world.getMinX(), from.getX() - distance)
        val maxX = min(world.getMaxX(), from.getX() + distance)
        val minY = max(world.getMinY(), from.getY() - distance)
        val maxY = min(world.getMaxY(), from.getY() + distance)
        return reuse?.also { it.reset(minX, maxX, minY, maxY) }
            ?: ctx.getShapeFactory().rect(minX, maxX, minY, maxY)
    }

    override fun calcBoxByDistFromPt_yHorizAxisDEG(
        from: Point,
        distance: Double,
        ctx: SpatialContext,
    ): Double = from.getY()

    override fun area(rect: Rectangle): Double = rect.getArea(null)

    override fun area(circle: Circle): Double = PI * circle.getRadius() * circle.getRadius()

    override fun equals(other: Any?): Boolean =
        this === other || (other is CartesianDistCalc && squared == other.squared)

    override fun hashCode(): Int = squared.hashCode()
}
