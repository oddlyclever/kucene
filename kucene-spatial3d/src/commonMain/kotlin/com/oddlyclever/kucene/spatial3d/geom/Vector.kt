/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.oddlyclever.kucene.spatial3d.geom

import com.oddlyclever.kucene.store.DataOutput
import kotlin.concurrent.Volatile
import kotlin.jvm.JvmField
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A 3D vector in Cartesian space `(x, y, z)`, not necessarily passing through the origin.
 */
public open class Vector {
    /** X coordinate. */
    @JvmField public val x: Double

    /** Y coordinate. */
    @JvmField public val y: Double

    /** Z coordinate. */
    @JvmField public val z: Double

    /** Construct from Cartesian `(x, y, z)` coordinates. */
    public constructor(x: Double, y: Double, z: Double) {
        this.x = x
        this.y = y
        this.z = z
    }

    /**
     * Construct a normalized vector perpendicular to vector [a] and `(bx, by, bz)`, refined via
     * Gram-Schmidt orthogonalization. Throws [IllegalArgumentException] if degenerate or parallel.
     */
    public constructor(a: Vector, bx: Double, by: Double, bz: Double) :
        this(a.x, a.y, a.z, bx, by, bz)

    /**
     * Construct a normalized vector perpendicular to `(ax, ay, az)` and `(bx, by, bz)`, refined
     * via Gram-Schmidt orthogonalization. Throws [IllegalArgumentException] if degenerate or
     * parallel.
     */
    public constructor(
        ax: Double,
        ay: Double,
        az: Double,
        bx: Double,
        by: Double,
        bz: Double,
    ) {
        val thisX = ay * bz - az * by
        val thisY = az * bx - ax * bz
        val thisZ = ax * by - ay * bx

        val mag = magnitude(thisX, thisY, thisZ)
        if (mag == 0.0) {
            throw IllegalArgumentException("Degenerate/parallel vector constructed")
        }
        val inverseMagnitude = 1.0 / mag

        var normalizeX = thisX * inverseMagnitude
        var normalizeY = thisY * inverseMagnitude
        var normalizeZ = thisZ * inverseMagnitude

        var i = 0
        while (true) {
            val currentDotProdA = ax * normalizeX + ay * normalizeY + az * normalizeZ
            val currentDotProdB = bx * normalizeX + by * normalizeY + bz * normalizeZ
            if (abs(currentDotProdA) < MINIMUM_GRAM_SCHMIDT_ENVELOPE &&
                abs(currentDotProdB) < MINIMUM_GRAM_SCHMIDT_ENVELOPE
            ) {
                break
            }
            val currentVectorX: Double
            val currentVectorY: Double
            val currentVectorZ: Double
            val currentDotProd: Double
            if (abs(currentDotProdA) > abs(currentDotProdB)) {
                currentVectorX = ax
                currentVectorY = ay
                currentVectorZ = az
                currentDotProd = currentDotProdA
            } else {
                currentVectorX = bx
                currentVectorY = by
                currentVectorZ = bz
                currentDotProd = currentDotProdB
            }

            normalizeX -= currentDotProd * currentVectorX
            normalizeY -= currentDotProd * currentVectorY
            normalizeZ -= currentDotProd * currentVectorZ
            val correctedMagnitude = magnitude(normalizeX, normalizeY, normalizeZ)
            val inverseCorrectedMagnitude = 1.0 / correctedMagnitude
            normalizeX *= inverseCorrectedMagnitude
            normalizeY *= inverseCorrectedMagnitude
            normalizeZ *= inverseCorrectedMagnitude
            if (i++ > 10) {
                throw IllegalArgumentException(
                    "Plane could not be constructed! Could not find a normal vector.",
                )
            }
        }
        this.x = normalizeX
        this.y = normalizeY
        this.z = normalizeZ
    }

    /**
     * Construct a normalized vector perpendicular to [a] and [b]. Throws
     * [IllegalArgumentException] if degenerate or parallel.
     */
    public constructor(a: Vector, b: Vector) : this(a, b.x, b.y, b.z)

    /**
     * Return a normalized unit vector in the same direction, or `null` if magnitude is below
     * [MINIMUM_RESOLUTION].
     */
    public open fun normalize(): Vector? {
        val denom = magnitude()
        if (denom < MINIMUM_RESOLUTION) {
            return null
        }
        val normFactor = 1.0 / denom
        return Vector(x * normFactor, y * normFactor, z * normFactor)
    }

    /** Compute dot product with [v]. */
    public fun dotProduct(v: Vector): Double = x * v.x + y * v.y + z * v.z

    /** Compute dot product with `(x, y, z)`. */
    public fun dotProduct(x: Double, y: Double, z: Double): Double =
        this.x * x + this.y * y + this.z * z

    /**
     * Return `true` if this point lies within every non-null membership predicate in [bounds] and
     * [moreBounds].
     */
    public fun isWithin(
        bounds: Array<out Membership?>,
        vararg moreBounds: Membership?,
    ): Boolean {
        for (bound in bounds) {
            if (bound != null && !bound.isWithin(this)) {
                return false
            }
        }
        for (bound in moreBounds) {
            if (bound != null && !bound.isWithin(this)) {
                return false
            }
        }
        return true
    }

    /** Return a translated vector `(x - xOffset, y - yOffset, z - zOffset)`. */
    public fun translate(xOffset: Double, yOffset: Double, zOffset: Double): Vector =
        Vector(x - xOffset, y - yOffset, z - zOffset)

    /** Rotate counter-clockwise in the XY plane by [angle] radians. */
    public fun rotateXY(angle: Double): Vector = rotateXY(sin(angle), cos(angle))

    /** Rotate counter-clockwise in the XY plane by `sinAngle`/`cosAngle`. */
    public fun rotateXY(sinAngle: Double, cosAngle: Double): Vector =
        Vector(x * cosAngle - y * sinAngle, x * sinAngle + y * cosAngle, z)

    /** Rotate counter-clockwise in the XZ plane by [angle] radians. */
    public fun rotateXZ(angle: Double): Vector = rotateXZ(sin(angle), cos(angle))

    /** Rotate counter-clockwise in the XZ plane by `sinAngle`/`cosAngle`. */
    public fun rotateXZ(sinAngle: Double, cosAngle: Double): Vector =
        Vector(x * cosAngle - z * sinAngle, y, x * sinAngle + z * cosAngle)

    /** Rotate counter-clockwise in the ZY plane by [angle] radians. */
    public fun rotateZY(angle: Double): Vector = rotateZY(sin(angle), cos(angle))

    /** Rotate counter-clockwise in the ZY plane by `sinAngle`/`cosAngle`. */
    public fun rotateZY(sinAngle: Double, cosAngle: Double): Vector =
        Vector(x, z * sinAngle + y * cosAngle, z * cosAngle - y * sinAngle)

    /** Compute squared straight-line distance to [v]. */
    public fun linearDistanceSquared(v: Vector): Double {
        val deltaX = x - v.x
        val deltaY = y - v.y
        val deltaZ = z - v.z
        return deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ
    }

    /** Compute squared straight-line distance to `(x, y, z)`. */
    public fun linearDistanceSquared(x: Double, y: Double, z: Double): Double {
        val deltaX = this.x - x
        val deltaY = this.y - y
        val deltaZ = this.z - z
        return deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ
    }

    /** Compute straight-line distance to [v]. */
    public fun linearDistance(v: Vector): Double = sqrt(linearDistanceSquared(v))

    /** Compute straight-line distance to `(x, y, z)`. */
    public fun linearDistance(x: Double, y: Double, z: Double): Double =
        sqrt(linearDistanceSquared(x, y, z))

    /** Compute squared perpendicular (normal) distance to [v]. */
    public fun normalDistanceSquared(v: Vector): Double {
        val t = dotProduct(v)
        val deltaX = x * t - v.x
        val deltaY = y * t - v.y
        val deltaZ = z * t - v.z
        return deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ
    }

    /** Compute squared perpendicular (normal) distance to `(x, y, z)`. */
    public fun normalDistanceSquared(x: Double, y: Double, z: Double): Double {
        val t = dotProduct(x, y, z)
        val deltaX = this.x * t - x
        val deltaY = this.y * t - y
        val deltaZ = this.z * t - z
        return deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ
    }

    /** Compute perpendicular (normal) distance to [v]. */
    public fun normalDistance(v: Vector): Double = sqrt(normalDistanceSquared(v))

    /** Compute perpendicular (normal) distance to `(x, y, z)`. */
    public fun normalDistance(x: Double, y: Double, z: Double): Double =
        sqrt(normalDistanceSquared(x, y, z))

    /** Compute Euclidean magnitude of this vector. */
    public open fun magnitude(): Double = magnitude(x, y, z)

    /** Return `true` if `(otherX, otherY, otherZ)` is within [MINIMUM_RESOLUTION] of this vector. */
    public fun isNumericallyIdentical(otherX: Double, otherY: Double, otherZ: Double): Boolean {
        val deltaX = x - otherX
        val deltaY = y - otherY
        val deltaZ = z - otherZ
        return deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ < MINIMUM_RESOLUTION_SQUARED
    }

    /** Return `true` if [other] is within [MINIMUM_RESOLUTION] of this vector. */
    public fun isNumericallyIdentical(other: Vector): Boolean {
        val deltaX = x - other.x
        val deltaY = y - other.y
        val deltaZ = z - other.z
        return deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ < MINIMUM_RESOLUTION_SQUARED
    }

    /** Return `true` if `(otherX, otherY, otherZ)` is parallel to this vector within tolerance. */
    public fun isParallel(otherX: Double, otherY: Double, otherZ: Double): Boolean {
        val thisX = y * otherZ - z * otherY
        val thisY = z * otherX - x * otherZ
        val thisZ = x * otherY - y * otherX
        return thisX * thisX + thisY * thisY + thisZ * thisZ < MINIMUM_RESOLUTION_SQUARED
    }

    /** Return `true` if [other] is parallel to this vector within tolerance. */
    public fun isParallel(other: Vector): Boolean {
        val thisX = y * other.z - z * other.y
        val thisY = z * other.x - x * other.z
        val thisZ = x * other.y - y * other.x
        return thisX * thisX + thisY * thisY + thisZ * thisZ < MINIMUM_RESOLUTION_SQUARED
    }

    override fun equals(other: Any?): Boolean {
        if (other !is Vector) return false
        return other.x == x && other.y == y && other.z == z
    }

    override fun hashCode(): Int {
        var result: Int
        var temp = x.toBits()
        result = (temp xor (temp ushr 32)).toInt()
        temp = y.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        temp = z.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        return result
    }

    override fun toString(): String = "[X=$x, Y=$y, Z=$z]"

    public companion object {
        /** Values with magnitude below this threshold are treated as zero. */
        public const val MINIMUM_RESOLUTION: Double = 1.0e-12

        /** Angular version of [MINIMUM_RESOLUTION]. */
        public const val MINIMUM_ANGULAR_RESOLUTION: Double = PI * MINIMUM_RESOLUTION

        /** Squared [MINIMUM_RESOLUTION]. */
        public const val MINIMUM_RESOLUTION_SQUARED: Double =
            MINIMUM_RESOLUTION * MINIMUM_RESOLUTION

        /** Cubed [MINIMUM_RESOLUTION]. */
        public const val MINIMUM_RESOLUTION_CUBED: Double =
            MINIMUM_RESOLUTION_SQUARED * MINIMUM_RESOLUTION

        private const val MINIMUM_GRAM_SCHMIDT_ENVELOPE: Double = MINIMUM_RESOLUTION * 0.5

        /** Compute Euclidean magnitude of `(x, y, z)`. */
        public fun magnitude(x: Double, y: Double, z: Double): Double = sqrt(x * x + y * y + z * z)

        /**
         * Evaluate `(A x B) . point` using Gram-Schmidt normalization and return `true` if its
         * magnitude is below [MINIMUM_RESOLUTION].
         */
        public fun crossProductEvaluateIsZero(a: Vector, b: Vector, point: Vector): Boolean {
            val thisX = a.y * b.z - a.z * b.y
            val thisY = a.z * b.x - a.x * b.z
            val thisZ = a.x * b.y - a.y * b.x

            val mag = magnitude(thisX, thisY, thisZ)
            if (mag == 0.0) {
                return true
            }

            val inverseMagnitude = 1.0 / mag
            var normalizeX = thisX * inverseMagnitude
            var normalizeY = thisY * inverseMagnitude
            var normalizeZ = thisZ * inverseMagnitude

            var i = 0
            while (true) {
                val currentDotProdA = a.x * normalizeX + a.y * normalizeY + a.z * normalizeZ
                val currentDotProdB = b.x * normalizeX + b.y * normalizeY + b.z * normalizeZ
                if (abs(currentDotProdA) < MINIMUM_GRAM_SCHMIDT_ENVELOPE &&
                    abs(currentDotProdB) < MINIMUM_GRAM_SCHMIDT_ENVELOPE
                ) {
                    break
                }
                val currentVectorX: Double
                val currentVectorY: Double
                val currentVectorZ: Double
                val currentDotProd: Double
                if (abs(currentDotProdA) > abs(currentDotProdB)) {
                    currentVectorX = a.x
                    currentVectorY = a.y
                    currentVectorZ = a.z
                    currentDotProd = currentDotProdA
                } else {
                    currentVectorX = b.x
                    currentVectorY = b.y
                    currentVectorZ = b.z
                    currentDotProd = currentDotProdB
                }

                normalizeX -= currentDotProd * currentVectorX
                normalizeY -= currentDotProd * currentVectorY
                normalizeZ -= currentDotProd * currentVectorZ
                val correctedMagnitude = magnitude(normalizeX, normalizeY, normalizeZ)
                val inverseCorrectedMagnitude = 1.0 / correctedMagnitude
                normalizeX *= inverseCorrectedMagnitude
                normalizeY *= inverseCorrectedMagnitude
                normalizeZ *= inverseCorrectedMagnitude
                if (i++ > 10) {
                    throw IllegalArgumentException(
                        "Plane could not be constructed! Could not find a normal vector.",
                    )
                }
            }
            return abs(normalizeX * point.x + normalizeY * point.y + normalizeZ * point.z) <
                MINIMUM_RESOLUTION
        }

        internal fun computeDesiredEllipsoidMagnitude(
            planetModel: PlanetModel,
            x: Double,
            y: Double,
            z: Double,
        ): Double = 1.0 / sqrt(
            x * x * planetModel.inverseXYScalingSquared +
                y * y * planetModel.inverseXYScalingSquared +
                z * z * planetModel.inverseZScalingSquared,
        )

        internal fun computeDesiredEllipsoidMagnitude(
            planetModel: PlanetModel,
            z: Double,
        ): Double = 1.0 / sqrt(
            (1.0 - z * z) * planetModel.inverseXYScalingSquared +
                z * z * planetModel.inverseZScalingSquared,
        )
    }
}

/**
 * A point on the surface of a spherical or ellipsoidal [PlanetModel].
 */
public open class GeoPoint : Vector, SerializableObject {
    @Volatile
    private var magnitudeValue: Double = Double.NEGATIVE_INFINITY

    @Volatile
    private var latitudeValue: Double = Double.NEGATIVE_INFINITY

    @Volatile
    private var longitudeValue: Double = Double.NEGATIVE_INFINITY

    /** Construct a surface point from precomputed trig values and radian `(lat, lon)`. */
    public constructor(
        planetModel: PlanetModel,
        sinLat: Double,
        sinLon: Double,
        cosLat: Double,
        cosLon: Double,
        lat: Double,
        lon: Double,
    ) : this(
        computeDesiredEllipsoidMagnitude(planetModel, cosLat * cosLon, cosLat * sinLon, sinLat),
        cosLat * cosLon,
        cosLat * sinLon,
        sinLat,
        lat,
        lon,
    )

    /** Construct a surface point from precomputed trig values without storing radian angles. */
    public constructor(
        planetModel: PlanetModel,
        sinLat: Double,
        sinLon: Double,
        cosLat: Double,
        cosLon: Double,
    ) : this(
        computeDesiredEllipsoidMagnitude(planetModel, cosLat * cosLon, cosLat * sinLon, sinLat),
        cosLat * cosLon,
        cosLat * sinLon,
        sinLat,
    )

    /** Construct a surface point from radian [lat] and [lon] on [planetModel]. */
    public constructor(planetModel: PlanetModel, lat: Double, lon: Double) :
        this(planetModel, sin(lat), sin(lon), cos(lat), cos(lon), lat, lon)

    /** Construct from explicit unchecked `(lat, lon, x, y, z)`. */
    public constructor(
        lat: Double,
        lon: Double,
        x: Double,
        y: Double,
        z: Double,
    ) : super(x, y, z) {
        this.latitudeValue = lat
        this.longitudeValue = lon
    }

    /** Construct from a unit `(x, y, z)` vector, ellipsoid [magnitude], and radian `(lat, lon)`. */
    public constructor(
        magnitude: Double,
        x: Double,
        y: Double,
        z: Double,
        lat: Double,
        lon: Double,
    ) : super(x * magnitude, y * magnitude, z * magnitude) {
        this.magnitudeValue = magnitude
        if (lat > PI * 0.5 || lat < -PI * 0.5) {
            throw IllegalArgumentException(
                "Latitude $lat is out of range: must range from -Math.PI/2 to Math.PI/2",
            )
        }
        if (lon < -PI || lon > PI) {
            throw IllegalArgumentException(
                "Longitude $lon is out of range: must range from -Math.PI to Math.PI",
            )
        }
        this.latitudeValue = lat
        this.longitudeValue = lon
    }

    /** Construct from a unit `(x, y, z)` vector and ellipsoid [magnitude]. */
    public constructor(
        magnitude: Double,
        x: Double,
        y: Double,
        z: Double,
    ) : super(x * magnitude, y * magnitude, z * magnitude) {
        this.magnitudeValue = magnitude
    }

    /** Construct directly from ellipsoid surface coordinates `(x, y, z)`. */
    public constructor(x: Double, y: Double, z: Double) : super(x, y, z)

    /** Compute angular arc distance in radians to [v]. */
    public fun arcDistance(v: Vector): Double =
        Tools.safeAcos(dotProduct(v) / (magnitude() * v.magnitude()))

    /** Compute angular arc distance in radians to `(x, y, z)`. */
    public fun arcDistance(x: Double, y: Double, z: Double): Double =
        Tools.safeAcos(dotProduct(x, y, z) / (magnitude() * Vector.magnitude(x, y, z)))

    /** Compute latitude in radians (lazily cached). */
    public fun getLatitude(): Double {
        var lat = latitudeValue
        if (lat == Double.NEGATIVE_INFINITY) {
            lat = asin(z / magnitude())
            latitudeValue = lat
        }
        return lat
    }

    /** Compute longitude in radians (lazily cached; `0.0` at the poles). */
    public fun getLongitude(): Double {
        var lon = longitudeValue
        if (lon == Double.NEGATIVE_INFINITY) {
            lon = if (abs(x) < MINIMUM_RESOLUTION && abs(y) < MINIMUM_RESOLUTION) {
                0.0
            } else {
                atan2(y, x)
            }
            longitudeValue = lon
        }
        return lon
    }

    override fun magnitude(): Double {
        var mag = magnitudeValue
        if (mag == Double.NEGATIVE_INFINITY) {
            mag = super.magnitude()
            magnitudeValue = mag
        }
        return mag
    }

    /** Return `true` if [p] matches all three coordinates within [MINIMUM_RESOLUTION]. */
    public fun isIdentical(p: GeoPoint): Boolean = isIdentical(p.x, p.y, p.z)

    /** Return `true` if `(x, y, z)` matches all three coordinates within [MINIMUM_RESOLUTION]. */
    public fun isIdentical(x: Double, y: Double, z: Double): Boolean =
        abs(this.x - x) < MINIMUM_RESOLUTION &&
            abs(this.y - y) < MINIMUM_RESOLUTION &&
            abs(this.z - z) < MINIMUM_RESOLUTION

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, getLatitude())
        SerializableObject.writeDouble(output, getLongitude())
        SerializableObject.writeDouble(output, x)
        SerializableObject.writeDouble(output, y)
        SerializableObject.writeDouble(output, z)
    }

    override fun toString(): String {
        if (longitudeValue == Double.NEGATIVE_INFINITY) {
            return super.toString()
        }
        return "[lat=${getLatitude()}, lon=${getLongitude()}(${super.toString()})]"
    }
}
