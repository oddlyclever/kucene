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

import kotlin.jvm.JvmField
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Plane `Ax + By + Cz + D = 0` in 3D space whose inherited `(x, y, z)` fields store `(A, B, C)`.
 */
public open class Plane : Vector {
    /** Plane offset `D` in `Ax + By + Cz + D = 0`. */
    @JvmField public val D: Double

    /** Construct a plane directly from all four equation coefficients. */
    public constructor(a: Double, b: Double, c: Double, d: Double) : super(a, b, c) {
        this.D = d
    }

    /** Construct a great-circle plane through the origin and points [a] and `(bx, by, bz)`. */
    public constructor(a: Vector, bx: Double, by: Double, bz: Double) : super(a, bx, by, bz) {
        this.D = 0.0
    }

    /** Construct a great-circle plane through the origin and points [a] and [b]. */
    public constructor(a: Vector, b: Vector) : super(a, b) {
        this.D = 0.0
    }

    /** Construct a horizontal plane on [planetModel] at `sin(latitude) = sinLat`. */
    public constructor(planetModel: PlanetModel, sinLat: Double) : super(0.0, 0.0, 1.0) {
        this.D = -sinLat * computeDesiredEllipsoidMagnitude(planetModel, sinLat)
    }

    /** Construct a vertical plane passing through the Z axis and `(x, y, 0)`. */
    public constructor(x: Double, y: Double) : super(y, -x, 0.0) {
        this.D = 0.0
    }

    /** Construct a plane with normal [v] and origin offset [d]. */
    public constructor(v: Vector, d: Double) : super(v.x, v.y, v.z) {
        this.D = d
    }

    /**
     * Construct a plane parallel to [basePlane] shifted just beyond [MINIMUM_RESOLUTION] in the
     * positive (`above = true`) or negative (`above = false`) direction.
     */
    public constructor(basePlane: Plane, above: Boolean) : this(
        basePlane.x,
        basePlane.y,
        basePlane.z,
        if (above) {
            (basePlane.D + MINIMUM_RESOLUTION).nextUp()
        } else {
            (basePlane.D - MINIMUM_RESOLUTION).nextDown()
        },
    )

    /** Evaluate `Ax + By + Cz + D` at [v]. */
    public fun evaluate(v: Vector): Double = dotProduct(v) + D

    /** Evaluate `Ax + By + Cz + D` at `(x, y, z)`. */
    public fun evaluate(x: Double, y: Double, z: Double): Double = dotProduct(x, y, z) + D

    /** Return `true` if `|evaluate(v)| < MINIMUM_RESOLUTION`. */
    public fun evaluateIsZero(v: Vector): Boolean = abs(evaluate(v)) < MINIMUM_RESOLUTION

    /** Return `true` if `|evaluate(x, y, z)| < MINIMUM_RESOLUTION`. */
    public fun evaluateIsZero(x: Double, y: Double, z: Double): Boolean =
        abs(evaluate(x, y, z)) < MINIMUM_RESOLUTION

    override fun normalize(): Plane? {
        val normVect = super.normalize() ?: return null
        return Plane(normVect, D)
    }

    /** Compute arc distance from this plane (bounded by [bounds]) on [planetModel] to [v]. */
    public fun arcDistance(
        planetModel: PlanetModel,
        v: GeoPoint,
        vararg bounds: Membership,
    ): Double = arcDistance(planetModel, v.x, v.y, v.z, *bounds)

    /** Compute arc distance from this plane (bounded by [bounds]) on [planetModel] to `(x, y, z)`. */
    public fun arcDistance(
        planetModel: PlanetModel,
        x: Double,
        y: Double,
        z: Double,
        vararg bounds: Membership,
    ): Double {
        if (evaluateIsZero(x, y, z)) {
            return if (meetsAllBounds(x, y, z, bounds)) 0.0 else Double.POSITIVE_INFINITY
        }

        val perpPlane = Plane(
            this.y * z - this.z * y,
            this.z * x - this.x * z,
            this.x * y - this.y * x,
            0.0,
        )
        val intersectionPoints = findIntersections(planetModel, perpPlane)
            ?: return Double.POSITIVE_INFINITY

        var minDistance = Double.POSITIVE_INFINITY
        for (intersectionPoint in intersectionPoints) {
            if (meetsAllBounds(intersectionPoint, bounds)) {
                val theDistance = intersectionPoint.arcDistance(x, y, z)
                if (theDistance < minDistance) {
                    minDistance = theDistance
                }
            }
        }
        return minDistance
    }

    /** Compute perpendicular (normal) distance from this plane (bounded by [bounds]) to [v]. */
    public fun normalDistance(v: Vector, vararg bounds: Membership): Double =
        normalDistance(v.x, v.y, v.z, *bounds)

    /** Compute perpendicular (normal) distance from this plane (bounded by [bounds]) to `(x, y, z)`. */
    public fun normalDistance(
        x: Double,
        y: Double,
        z: Double,
        vararg bounds: Membership,
    ): Double {
        val dist = evaluate(x, y, z)
        val perpX = x - dist * this.x
        val perpY = y - dist * this.y
        val perpZ = z - dist * this.z
        if (!meetsAllBounds(perpX, perpY, perpZ, bounds)) {
            return Double.POSITIVE_INFINITY
        }
        return abs(dist)
    }

    /** Compute squared perpendicular (normal) distance from this plane to [v]. */
    public fun normalDistanceSquared(v: Vector, vararg bounds: Membership): Double =
        normalDistanceSquared(v.x, v.y, v.z, *bounds)

    /** Compute squared perpendicular (normal) distance from this plane to `(x, y, z)`. */
    public fun normalDistanceSquared(
        x: Double,
        y: Double,
        z: Double,
        vararg bounds: Membership,
    ): Double {
        val normal = normalDistance(x, y, z, *bounds)
        if (normal == Double.POSITIVE_INFINITY) {
            return normal
        }
        return normal * normal
    }

    /** Compute straight-line distance from this plane on [planetModel] to [v]. */
    public fun linearDistance(
        planetModel: PlanetModel,
        v: GeoPoint,
        vararg bounds: Membership,
    ): Double = linearDistance(planetModel, v.x, v.y, v.z, *bounds)

    /** Compute straight-line distance from this plane on [planetModel] to `(x, y, z)`. */
    public fun linearDistance(
        planetModel: PlanetModel,
        x: Double,
        y: Double,
        z: Double,
        vararg bounds: Membership,
    ): Double {
        if (evaluateIsZero(x, y, z)) {
            return if (meetsAllBounds(x, y, z, bounds)) 0.0 else Double.POSITIVE_INFINITY
        }

        val perpPlane = Plane(
            this.y * z - this.z * y,
            this.z * x - this.x * z,
            this.x * y - this.y * x,
            0.0,
        )
        val intersectionPoints = findIntersections(planetModel, perpPlane)
            ?: return Double.POSITIVE_INFINITY

        var minDistance = Double.POSITIVE_INFINITY
        for (intersectionPoint in intersectionPoints) {
            if (meetsAllBounds(intersectionPoint, bounds)) {
                val theDistance = intersectionPoint.linearDistance(x, y, z)
                if (theDistance < minDistance) {
                    minDistance = theDistance
                }
            }
        }
        return minDistance
    }

    /** Compute squared straight-line distance from this plane on [planetModel] to [v]. */
    public fun linearDistanceSquared(
        planetModel: PlanetModel,
        v: GeoPoint,
        vararg bounds: Membership,
    ): Double = linearDistanceSquared(planetModel, v.x, v.y, v.z, *bounds)

    /** Compute squared straight-line distance from this plane on [planetModel] to `(x, y, z)`. */
    public fun linearDistanceSquared(
        planetModel: PlanetModel,
        x: Double,
        y: Double,
        z: Double,
        vararg bounds: Membership,
    ): Double {
        val linearDist = linearDistance(planetModel, x, y, z, *bounds)
        return linearDist * linearDist
    }

    /**
     * Interpolate points on the intersection of this plane and [planetModel] between [start] and
     * [end] at each fractional arc offset in [proportions].
     */
    public fun interpolate(
        planetModel: PlanetModel,
        start: GeoPoint,
        end: GeoPoint,
        proportions: DoubleArray,
    ): Array<GeoPoint> {
        var a = x
        var b = y
        var c = z

        val transX = -D * a
        val transY = -D * b
        val transZ = -D * c

        val cosRA: Double
        val sinRA: Double
        val cosHA: Double
        val sinHA: Double

        val mag = magnitude()
        if (mag >= MINIMUM_RESOLUTION) {
            val denom = 1.0 / mag
            a *= denom
            b *= denom
            c *= denom

            val xyMagnitude = sqrt(a * a + b * b)
            if (xyMagnitude >= MINIMUM_RESOLUTION) {
                val xyDenom = 1.0 / xyMagnitude
                cosRA = a * xyDenom
                sinRA = -b * xyDenom
            } else {
                cosRA = 1.0
                sinRA = 0.0
            }

            sinHA = xyMagnitude
            cosHA = c
        } else {
            cosRA = 1.0
            sinRA = 0.0
            cosHA = 1.0
            sinHA = 0.0
        }

        val modifiedStart = modify(start, transX, transY, transZ, sinRA, cosRA, sinHA, cosHA)
        val modifiedEnd = modify(end, transX, transY, transZ, sinRA, cosRA, sinHA, cosHA)
        if (abs(modifiedStart.z) >= MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("Start point was not on plane: ${modifiedStart.z}")
        }
        if (abs(modifiedEnd.z) >= MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("End point was not on plane: ${modifiedEnd.z}")
        }

        val startAngle = atan2(modifiedStart.y, modifiedStart.x)
        val endAngle = atan2(modifiedEnd.y, modifiedEnd.x)
        val startMagnitude =
            sqrt(modifiedStart.x * modifiedStart.x + modifiedStart.y * modifiedStart.y)

        var newEndAngle = endAngle
        while (newEndAngle < startAngle) {
            newEndAngle += PI * 2.0
        }

        val delta = if (newEndAngle - startAngle <= PI) {
            newEndAngle - startAngle
        } else {
            var newStartAngle = startAngle
            while (newStartAngle < endAngle) {
                newStartAngle += PI * 2.0
            }
            newStartAngle - endAngle
        }

        return Array(proportions.size) { i ->
            val newAngle = startAngle + proportions[i] * delta
            val newVector = Vector(cos(newAngle) * startMagnitude, sin(newAngle) * startMagnitude, 0.0)
            reverseModify(planetModel, newVector, transX, transY, transZ, sinRA, cosRA, sinHA, cosHA)
        }
    }

    /**
     * Find intersections between this plane and [q] on [planetModel] within [bounds], returning
     * `null` if the planes are numerically identical.
     */
    public fun findIntersections(
        planetModel: PlanetModel,
        q: Plane,
        vararg bounds: Membership,
    ): Array<GeoPoint>? {
        if (isNumericallyIdentical(q)) {
            return null
        }
        return findIntersections(planetModel, q, bounds, NO_BOUNDS)
    }

    /**
     * Find strict crossings (two distinct intersection points) between this plane and [q] on
     * [planetModel] within [bounds], returning `null` if the planes are numerically identical.
     */
    public fun findCrossings(
        planetModel: PlanetModel,
        q: Plane,
        vararg bounds: Membership,
    ): Array<GeoPoint>? {
        if (isNumericallyIdentical(q)) {
            return null
        }
        return findCrossings(planetModel, q, bounds, NO_BOUNDS)
    }

    /**
     * Internal intersection solver between this plane and [q] on [planetModel] respecting [bounds]
     * and [moreBounds].
     */
    internal fun findIntersections(
        planetModel: PlanetModel,
        q: Plane,
        bounds: Array<out Membership?>,
        moreBounds: Array<out Membership?>,
    ): Array<GeoPoint> {
        val lineVectorX = y * q.z - z * q.y
        val lineVectorY = z * q.x - x * q.z
        val lineVectorZ = x * q.y - y * q.x
        if (abs(lineVectorX) < MINIMUM_RESOLUTION &&
            abs(lineVectorY) < MINIMUM_RESOLUTION &&
            abs(lineVectorZ) < MINIMUM_RESOLUTION
        ) {
            return NO_POINTS
        }

        val x0: Double
        val y0: Double
        val z0: Double
        val denomYZ = this.y * q.z - this.z * q.y
        val denomXZ = this.x * q.z - this.z * q.x
        val denomXY = this.x * q.y - this.y * q.x
        if (abs(denomYZ) >= abs(denomXZ) && abs(denomYZ) >= abs(denomXY)) {
            if (abs(denomYZ) < MINIMUM_RESOLUTION_SQUARED) {
                return NO_POINTS
            }
            val denom = 1.0 / denomYZ
            x0 = 0.0
            y0 = (-this.D * q.z - this.z * -q.D) * denom
            z0 = (this.y * -q.D + this.D * q.y) * denom
        } else if (abs(denomXZ) >= abs(denomXY) && abs(denomXZ) >= abs(denomYZ)) {
            if (abs(denomXZ) < MINIMUM_RESOLUTION_SQUARED) {
                return NO_POINTS
            }
            val denom = 1.0 / denomXZ
            x0 = (-this.D * q.z - this.z * -q.D) * denom
            y0 = 0.0
            z0 = (this.x * -q.D + this.D * q.x) * denom
        } else {
            if (abs(denomXY) < MINIMUM_RESOLUTION_SQUARED) {
                return NO_POINTS
            }
            val denom = 1.0 / denomXY
            x0 = (-this.D * q.y - this.y * -q.D) * denom
            y0 = (this.x * -q.D + this.D * q.x) * denom
            z0 = 0.0
        }

        val bigA =
            lineVectorX * lineVectorX * planetModel.inverseXYScalingSquared +
                lineVectorY * lineVectorY * planetModel.inverseXYScalingSquared +
                lineVectorZ * lineVectorZ * planetModel.inverseZScalingSquared
        val bigB = 2.0 * (
            lineVectorX * x0 * planetModel.inverseXYScalingSquared +
                lineVectorY * y0 * planetModel.inverseXYScalingSquared +
                lineVectorZ * z0 * planetModel.inverseZScalingSquared
            )
        val bigC =
            x0 * x0 * planetModel.inverseXYScalingSquared +
                y0 * y0 * planetModel.inverseXYScalingSquared +
                z0 * z0 * planetModel.inverseZScalingSquared - 1.0

        val bSquaredMinus = bigB * bigB - 4.0 * bigA * bigC
        if (abs(bSquaredMinus) < MINIMUM_RESOLUTION_SQUARED) {
            val inverse2A = 1.0 / (2.0 * bigA)
            val t = -bigB * inverse2A
            val pointX = lineVectorX * t + x0
            val pointY = lineVectorY * t + y0
            val pointZ = lineVectorZ * t + z0
            if (!meetsAllBounds(pointX, pointY, pointZ, bounds, moreBounds)) {
                return NO_POINTS
            }
            return arrayOf(GeoPoint(pointX, pointY, pointZ))
        } else if (bSquaredMinus > 0.0) {
            val inverse2A = 1.0 / (2.0 * bigA)
            val sqrtTerm = sqrt(bSquaredMinus)
            val t1 = (-bigB + sqrtTerm) * inverse2A
            val t2 = (-bigB - sqrtTerm) * inverse2A
            val point1X = lineVectorX * t1 + x0
            val point1Y = lineVectorY * t1 + y0
            val point1Z = lineVectorZ * t1 + z0
            val point2X = lineVectorX * t2 + x0
            val point2Y = lineVectorY * t2 + y0
            val point2Z = lineVectorZ * t2 + z0
            val point1Valid = meetsAllBounds(point1X, point1Y, point1Z, bounds, moreBounds)
            val point2Valid = meetsAllBounds(point2X, point2Y, point2Z, bounds, moreBounds)
            if (point1Valid && point2Valid) {
                return arrayOf(
                    GeoPoint(point1X, point1Y, point1Z),
                    GeoPoint(point2X, point2Y, point2Z),
                )
            }
            if (point1Valid) {
                return arrayOf(GeoPoint(point1X, point1Y, point1Z))
            }
            if (point2Valid) {
                return arrayOf(GeoPoint(point2X, point2Y, point2Z))
            }
            return NO_POINTS
        } else {
            return NO_POINTS
        }
    }

    /**
     * Internal strict crossing solver between this plane and [q] on [planetModel] respecting
     * [bounds] and [moreBounds].
     */
    internal fun findCrossings(
        planetModel: PlanetModel,
        q: Plane,
        bounds: Array<out Membership?>,
        moreBounds: Array<out Membership?>,
    ): Array<GeoPoint> {
        val lineVectorX = y * q.z - z * q.y
        val lineVectorY = z * q.x - x * q.z
        val lineVectorZ = x * q.y - y * q.x
        if (abs(lineVectorX) < MINIMUM_RESOLUTION &&
            abs(lineVectorY) < MINIMUM_RESOLUTION &&
            abs(lineVectorZ) < MINIMUM_RESOLUTION
        ) {
            return NO_POINTS
        }

        val x0: Double
        val y0: Double
        val z0: Double
        val denomYZ = this.y * q.z - this.z * q.y
        val denomXZ = this.x * q.z - this.z * q.x
        val denomXY = this.x * q.y - this.y * q.x
        if (abs(denomYZ) >= abs(denomXZ) && abs(denomYZ) >= abs(denomXY)) {
            if (abs(denomYZ) < MINIMUM_RESOLUTION_SQUARED) {
                return NO_POINTS
            }
            val denom = 1.0 / denomYZ
            x0 = 0.0
            y0 = (-this.D * q.z - this.z * -q.D) * denom
            z0 = (this.y * -q.D + this.D * q.y) * denom
        } else if (abs(denomXZ) >= abs(denomXY) && abs(denomXZ) >= abs(denomYZ)) {
            if (abs(denomXZ) < MINIMUM_RESOLUTION_SQUARED) {
                return NO_POINTS
            }
            val denom = 1.0 / denomXZ
            x0 = (-this.D * q.z - this.z * -q.D) * denom
            y0 = 0.0
            z0 = (this.x * -q.D + this.D * q.x) * denom
        } else {
            if (abs(denomXY) < MINIMUM_RESOLUTION_SQUARED) {
                return NO_POINTS
            }
            val denom = 1.0 / denomXY
            x0 = (-this.D * q.y - this.y * -q.D) * denom
            y0 = (this.x * -q.D + this.D * q.x) * denom
            z0 = 0.0
        }

        val bigA =
            lineVectorX * lineVectorX * planetModel.inverseXYScalingSquared +
                lineVectorY * lineVectorY * planetModel.inverseXYScalingSquared +
                lineVectorZ * lineVectorZ * planetModel.inverseZScalingSquared
        val bigB = 2.0 * (
            lineVectorX * x0 * planetModel.inverseXYScalingSquared +
                lineVectorY * y0 * planetModel.inverseXYScalingSquared +
                lineVectorZ * z0 * planetModel.inverseZScalingSquared
            )
        val bigC =
            x0 * x0 * planetModel.inverseXYScalingSquared +
                y0 * y0 * planetModel.inverseXYScalingSquared +
                z0 * z0 * planetModel.inverseZScalingSquared - 1.0

        val bSquaredMinus = bigB * bigB - 4.0 * bigA * bigC
        if (abs(bSquaredMinus) < MINIMUM_RESOLUTION_SQUARED) {
            return NO_POINTS
        } else if (bSquaredMinus > 0.0) {
            val inverse2A = 1.0 / (2.0 * bigA)
            val sqrtTerm = sqrt(bSquaredMinus)
            val t1 = (-bigB + sqrtTerm) * inverse2A
            val t2 = (-bigB - sqrtTerm) * inverse2A
            val point1X = lineVectorX * t1 + x0
            val point1Y = lineVectorY * t1 + y0
            val point1Z = lineVectorZ * t1 + z0
            val point2X = lineVectorX * t2 + x0
            val point2Y = lineVectorY * t2 + y0
            val point2Z = lineVectorZ * t2 + z0
            val point1Valid = meetsAllBounds(point1X, point1Y, point1Z, bounds, moreBounds)
            val point2Valid = meetsAllBounds(point2X, point2Y, point2Z, bounds, moreBounds)
            if (point1Valid && point2Valid) {
                return arrayOf(
                    GeoPoint(point1X, point1Y, point1Z),
                    GeoPoint(point2X, point2Y, point2Z),
                )
            }
            if (point1Valid) {
                return arrayOf(GeoPoint(point1X, point1Y, point1Z))
            }
            if (point2Valid) {
                return arrayOf(GeoPoint(point2X, point2Y, point2Z))
            }
            return NO_POINTS
        } else {
            return NO_POINTS
        }
    }

    /**
     * Record intersection bounds for this plane and [q] taking the `D +/- MINIMUM_RESOLUTION`
     * error envelopes into account.
     */
    protected fun findIntersectionBounds(
        planetModel: PlanetModel,
        boundsInfo: Bounds,
        q: Plane,
        vararg bounds: Membership,
    ) {
        val lineVectorX = y * q.z - z * q.y
        val lineVectorY = z * q.x - x * q.z
        val lineVectorZ = x * q.y - y * q.x
        if (abs(lineVectorX) < MINIMUM_RESOLUTION &&
            abs(lineVectorY) < MINIMUM_RESOLUTION &&
            abs(lineVectorZ) < MINIMUM_RESOLUTION
        ) {
            return
        }

        val denomYZ = this.y * q.z - this.z * q.y
        val denomXZ = this.x * q.z - this.z * q.x
        val denomXY = this.x * q.y - this.y * q.x
        val dPlus = D + MINIMUM_RESOLUTION
        val dMinus = D - MINIMUM_RESOLUTION
        val qDPlus = q.D + MINIMUM_RESOLUTION
        val qDMinus = q.D - MINIMUM_RESOLUTION

        if (abs(denomYZ) >= abs(denomXZ) && abs(denomYZ) >= abs(denomXY)) {
            if (abs(denomYZ) < MINIMUM_RESOLUTION_SQUARED) return
            val denom = 1.0 / denomYZ
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, 0.0, (-dPlus * q.z - z * -qDPlus) * denom, (y * -qDPlus + dPlus * q.y) * denom, bounds)
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, 0.0, (-dMinus * q.z - z * -qDPlus) * denom, (y * -qDPlus + dMinus * q.y) * denom, bounds)
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, 0.0, (-dPlus * q.z - z * -qDMinus) * denom, (y * -qDMinus + dPlus * q.y) * denom, bounds)
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, 0.0, (-dMinus * q.z - z * -qDMinus) * denom, (y * -qDMinus + dMinus * q.y) * denom, bounds)
        } else if (abs(denomXZ) >= abs(denomXY) && abs(denomXZ) >= abs(denomYZ)) {
            if (abs(denomXZ) < MINIMUM_RESOLUTION_SQUARED) return
            val denom = 1.0 / denomXZ
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, (-dPlus * q.z - z * -qDPlus) * denom, 0.0, (x * -qDPlus + dPlus * q.x) * denom, bounds)
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, (-dMinus * q.z - z * -qDPlus) * denom, 0.0, (x * -qDPlus + dMinus * q.x) * denom, bounds)
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, (-dPlus * q.z - z * -qDMinus) * denom, 0.0, (x * -qDMinus + dPlus * q.x) * denom, bounds)
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, (-dMinus * q.z - z * -qDMinus) * denom, 0.0, (x * -qDMinus + dMinus * q.x) * denom, bounds)
        } else {
            if (abs(denomXY) < MINIMUM_RESOLUTION_SQUARED) return
            val denom = 1.0 / denomXY
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, (-dPlus * q.y - y * -qDPlus) * denom, (x * -qDPlus + dPlus * q.x) * denom, 0.0, bounds)
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, (-dMinus * q.y - y * -qDPlus) * denom, (x * -qDPlus + dMinus * q.x) * denom, 0.0, bounds)
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, (-dPlus * q.y - y * -qDMinus) * denom, (x * -qDMinus + dPlus * q.x) * denom, 0.0, bounds)
            recordLineBounds(planetModel, boundsInfo, lineVectorX, lineVectorY, lineVectorZ, (-dMinus * q.y - y * -qDMinus) * denom, (x * -qDMinus + dMinus * q.x) * denom, 0.0, bounds)
        }
    }

    /** Accumulate XYZ bounds for the intersection of this plane and [p] within [bounds]. */
    public fun recordBounds(
        planetModel: PlanetModel,
        boundsInfo: XYZBounds,
        p: Plane,
        vararg bounds: Membership,
    ) {
        findIntersectionBounds(planetModel, boundsInfo, p, *bounds)
    }

    /** Accumulate XYZ bounds for this plane intersected with [planetModel] within [bounds]. */
    public fun recordBounds(
        planetModel: PlanetModel,
        boundsInfo: XYZBounds,
        vararg bounds: Membership,
    ) {
        val aCoeff = this.x
        val bCoeff = this.y
        val cCoeff = this.z

        if (!boundsInfo.isSmallestMinZ(planetModel) || !boundsInfo.isLargestMaxZ(planetModel)) {
            if (abs(aCoeff) >= MINIMUM_RESOLUTION || abs(bCoeff) >= MINIMUM_RESOLUTION) {
                val normalizedZPlane = constructNormalizedZPlane(aCoeff, bCoeff)
                if (normalizedZPlane != null) {
                    val points = findIntersections(planetModel, normalizedZPlane, bounds, NO_BOUNDS)
                    for (point in points) {
                        addPoint(boundsInfo, bounds, point)
                    }
                }
            } else {
                var points = findIntersections(planetModel, normalYPlane, NO_BOUNDS, NO_BOUNDS)
                if (points.isEmpty()) {
                    points = findIntersections(planetModel, normalXPlane, NO_BOUNDS, NO_BOUNDS)
                }
                if (points.isEmpty()) {
                    boundsInfo.addZValue(GeoPoint(0.0, 0.0, -this.z))
                } else {
                    boundsInfo.addZValue(points[0])
                }
            }
        }

        val k = 1.0 / (
            (x * x + y * y) * planetModel.xyScaling * planetModel.xyScaling +
                z * z * planetModel.zScaling * planetModel.zScaling
            )
        val abSquared = planetModel.xyScaling * planetModel.xyScaling
        val cSquared = planetModel.zScaling * planetModel.zScaling
        val aSquared = aCoeff * aCoeff
        val bSquared = bCoeff * bCoeff
        val cCoeffSquared = cCoeff * cCoeff

        val r = 2.0 * D * k
        val rSquared = r * r

        if (!boundsInfo.isSmallestMinX(planetModel) || !boundsInfo.isLargestMaxX(planetModel)) {
            val q = aCoeff * abSquared * k
            val qSquared = q * q

            val quadA =
                aSquared * abSquared * rSquared +
                    bSquared * abSquared * rSquared +
                    cCoeffSquared * cSquared * rSquared - 4.0
            val quadB =
                -2.0 * aCoeff * abSquared * r +
                    2.0 * aSquared * abSquared * r * q +
                    2.0 * bSquared * abSquared * r * q +
                    2.0 * cCoeffSquared * cSquared * r * q
            val quadC =
                abSquared -
                    2.0 * aCoeff * abSquared * q +
                    aSquared * abSquared * qSquared +
                    bSquared * abSquared * qSquared +
                    cCoeffSquared * cSquared * qSquared

            if (abs(quadA) >= MINIMUM_RESOLUTION_SQUARED) {
                val sqrtTerm = quadB * quadB - 4.0 * quadA * quadC
                if (abs(sqrtTerm) < MINIMUM_RESOLUTION_SQUARED) {
                    val m = -quadB / (2.0 * quadA)
                    if (abs(m) >= MINIMUM_RESOLUTION) {
                        val l = r * m + q
                        val denom0 = 0.5 / m
                        val thePoint = GeoPoint(
                            (1.0 - l * aCoeff) * abSquared * denom0,
                            -l * bCoeff * abSquared * denom0,
                            -l * cCoeff * cSquared * denom0,
                        )
                        addPoint(boundsInfo, bounds, thePoint)
                    } else {
                        boundsInfo.addXValue(-D / aCoeff)
                    }
                } else if (sqrtTerm > 0.0) {
                    val sqrtResult = sqrt(sqrtTerm)
                    val commonDenom = 0.5 / quadA
                    val m1 = (-quadB + sqrtResult) * commonDenom
                    val m2 = (-quadB - sqrtResult) * commonDenom
                    if (abs(m1) >= MINIMUM_RESOLUTION || abs(m2) >= MINIMUM_RESOLUTION) {
                        val l1 = r * m1 + q
                        val l2 = r * m2 + q
                        val denom1 = 0.5 / m1
                        val denom2 = 0.5 / m2
                        addPoint(
                            boundsInfo,
                            bounds,
                            GeoPoint(
                                (1.0 - l1 * aCoeff) * abSquared * denom1,
                                -l1 * bCoeff * abSquared * denom1,
                                -l1 * cCoeff * cSquared * denom1,
                            ),
                        )
                        addPoint(
                            boundsInfo,
                            bounds,
                            GeoPoint(
                                (1.0 - l2 * aCoeff) * abSquared * denom2,
                                -l2 * bCoeff * abSquared * denom2,
                                -l2 * cCoeff * cSquared * denom2,
                            ),
                        )
                    } else {
                        boundsInfo.addXValue(-D / aCoeff)
                    }
                }
            } else if (abs(quadB) > MINIMUM_RESOLUTION_SQUARED) {
                val m = -quadC / quadB
                val l = r * m + q
                val denom0 = 0.5 / m
                addPoint(
                    boundsInfo,
                    bounds,
                    GeoPoint(
                        (1.0 - l * aCoeff) * abSquared * denom0,
                        -l * bCoeff * abSquared * denom0,
                        -l * cCoeff * cSquared * denom0,
                    ),
                )
            }
        }

        if (!boundsInfo.isSmallestMinY(planetModel) || !boundsInfo.isLargestMaxY(planetModel)) {
            val q = bCoeff * abSquared * k
            val qSquared = q * q

            val quadA =
                aSquared * abSquared * rSquared +
                    bSquared * abSquared * rSquared +
                    cCoeffSquared * cSquared * rSquared - 4.0
            val quadB =
                2.0 * aSquared * abSquared * r * q -
                    2.0 * bCoeff * abSquared * r +
                    2.0 * bSquared * abSquared * r * q +
                    2.0 * cCoeffSquared * cSquared * r * q
            val quadC =
                aSquared * abSquared * qSquared +
                    abSquared -
                    2.0 * bCoeff * abSquared * q +
                    bSquared * abSquared * qSquared +
                    cCoeffSquared * cSquared * qSquared

            if (abs(quadA) >= MINIMUM_RESOLUTION_SQUARED) {
                val sqrtTerm = quadB * quadB - 4.0 * quadA * quadC
                if (abs(sqrtTerm) < MINIMUM_RESOLUTION_SQUARED) {
                    val m = -quadB / (2.0 * quadA)
                    if (abs(m) >= MINIMUM_RESOLUTION) {
                        val l = r * m + q
                        val denom0 = 0.5 / m
                        addPoint(
                            boundsInfo,
                            bounds,
                            GeoPoint(
                                -l * aCoeff * abSquared * denom0,
                                (1.0 - l * bCoeff) * abSquared * denom0,
                                -l * cCoeff * cSquared * denom0,
                            ),
                        )
                    } else {
                        boundsInfo.addYValue(-D / bCoeff)
                    }
                } else if (sqrtTerm > 0.0) {
                    val sqrtResult = sqrt(sqrtTerm)
                    val commonDenom = 0.5 / quadA
                    val m1 = (-quadB + sqrtResult) * commonDenom
                    val m2 = (-quadB - sqrtResult) * commonDenom
                    if (abs(m1) >= MINIMUM_RESOLUTION || abs(m2) >= MINIMUM_RESOLUTION) {
                        val l1 = r * m1 + q
                        val l2 = r * m2 + q
                        val denom1 = 0.5 / m1
                        val denom2 = 0.5 / m2
                        addPoint(
                            boundsInfo,
                            bounds,
                            GeoPoint(
                                -l1 * aCoeff * abSquared * denom1,
                                (1.0 - l1 * bCoeff) * abSquared * denom1,
                                -l1 * cCoeff * cSquared * denom1,
                            ),
                        )
                        addPoint(
                            boundsInfo,
                            bounds,
                            GeoPoint(
                                -l2 * aCoeff * abSquared * denom2,
                                (1.0 - l2 * bCoeff) * abSquared * denom2,
                                -l2 * cCoeff * cSquared * denom2,
                            ),
                        )
                    } else {
                        boundsInfo.addYValue(-D / bCoeff)
                    }
                }
            } else if (abs(quadB) > MINIMUM_RESOLUTION_SQUARED) {
                val m = -quadC / quadB
                val l = r * m + q
                val denom0 = 0.5 / m
                addPoint(
                    boundsInfo,
                    bounds,
                    GeoPoint(
                        -l * aCoeff * abSquared * denom0,
                        (1.0 - l * bCoeff) * abSquared * denom0,
                        -l * cCoeff * cSquared * denom0,
                    ),
                )
            }
        }
    }

    /** Accumulate lat/lon bounds for the intersection of this plane and [p] within [bounds]. */
    public fun recordBounds(
        planetModel: PlanetModel,
        boundsInfo: LatLonBounds,
        p: Plane,
        vararg bounds: Membership,
    ) {
        findIntersectionBounds(planetModel, boundsInfo, p, *bounds)
    }

    /** Accumulate lat/lon bounds for this plane intersected with [planetModel] within [bounds]. */
    public fun recordBounds(
        planetModel: PlanetModel,
        boundsInfo: LatLonBounds,
        vararg bounds: Membership,
    ) {
        val aCoeff = this.x
        val bCoeff = this.y
        val cCoeff = this.z

        if (!boundsInfo.checkNoTopLatitudeBound() || !boundsInfo.checkNoBottomLatitudeBound()) {
            if (abs(aCoeff) >= MINIMUM_RESOLUTION || abs(bCoeff) >= MINIMUM_RESOLUTION) {
                val verticalPlane = constructNormalizedZPlane(aCoeff, bCoeff)
                if (verticalPlane != null) {
                    val points = findIntersections(planetModel, verticalPlane, bounds, NO_BOUNDS)
                    for (point in points) {
                        addPoint(boundsInfo, bounds, point)
                    }
                }
            } else {
                var points = findIntersections(planetModel, normalXPlane, NO_BOUNDS, NO_BOUNDS)
                if (points.isEmpty()) {
                    points = findIntersections(planetModel, normalYPlane, NO_BOUNDS, NO_BOUNDS)
                }
                if (points.isEmpty()) {
                    boundsInfo.addZValue(GeoPoint(0.0, 0.0, -this.z))
                } else {
                    boundsInfo.addZValue(points[0])
                }
            }
        }

        if (!boundsInfo.checkNoLongitudeBound()) {
            if (abs(cCoeff) < MINIMUM_RESOLUTION) {
                if (abs(D) >= MINIMUM_RESOLUTION) {
                    if (abs(aCoeff) > abs(bCoeff)) {
                        val quadA =
                            bCoeff * bCoeff * planetModel.inverseXYScalingSquared +
                                aCoeff * aCoeff * planetModel.inverseXYScalingSquared
                        val quadB = 2.0 * bCoeff * D * planetModel.inverseXYScalingSquared
                        val quadC =
                            D * D * planetModel.inverseXYScalingSquared - aCoeff * aCoeff

                        val sqrtClause = quadB * quadB - 4.0 * quadA * quadC
                        if (abs(sqrtClause) < MINIMUM_RESOLUTION_SQUARED) {
                            val y0 = -quadB / (2.0 * quadA)
                            val x0 = (-D - bCoeff * y0) / aCoeff
                            addPoint(boundsInfo, bounds, GeoPoint(x0, y0, 0.0))
                        } else if (sqrtClause > 0.0) {
                            val sqrtResult = sqrt(sqrtClause)
                            val denom = 1.0 / (2.0 * quadA)
                            val aDenom = 1.0 / aCoeff
                            val y0a = (-quadB + sqrtResult) * denom
                            val y0b = (-quadB - sqrtResult) * denom
                            val x0a = (-D - bCoeff * y0a) * aDenom
                            val x0b = (-D - bCoeff * y0b) * aDenom
                            addPoint(boundsInfo, bounds, GeoPoint(x0a, y0a, 0.0))
                            addPoint(boundsInfo, bounds, GeoPoint(x0b, y0b, 0.0))
                        }
                    } else {
                        val quadA =
                            bCoeff * bCoeff * planetModel.inverseXYScalingSquared +
                                aCoeff * aCoeff * planetModel.inverseXYScalingSquared
                        val quadB = 2.0 * aCoeff * D * planetModel.inverseXYScalingSquared
                        val quadC =
                            D * D * planetModel.inverseXYScalingSquared - bCoeff * bCoeff

                        val sqrtClause = quadB * quadB - 4.0 * quadA * quadC
                        if (abs(sqrtClause) < MINIMUM_RESOLUTION_SQUARED) {
                            val x0 = -quadB / (2.0 * quadA)
                            val y0 = (-D - aCoeff * x0) / bCoeff
                            addPoint(boundsInfo, bounds, GeoPoint(x0, y0, 0.0))
                        } else if (sqrtClause > 0.0) {
                            val sqrtResult = sqrt(sqrtClause)
                            val denom = 1.0 / (2.0 * quadA)
                            val bDenom = 1.0 / bCoeff
                            val x0a = (-quadB + sqrtResult) * denom
                            val x0b = (-quadB - sqrtResult) * denom
                            val y0a = (-D - aCoeff * x0a) * bDenom
                            val y0b = (-D - aCoeff * x0b) * bDenom
                            addPoint(boundsInfo, bounds, GeoPoint(x0a, y0a, 0.0))
                            addPoint(boundsInfo, bounds, GeoPoint(x0b, y0b, 0.0))
                        }
                    }
                }
            } else {
                val bigE =
                    aCoeff * aCoeff * planetModel.inverseZScalingSquared +
                        cCoeff * cCoeff * planetModel.inverseXYScalingSquared
                val bigF =
                    bCoeff * bCoeff * planetModel.inverseZScalingSquared +
                        cCoeff * cCoeff * planetModel.inverseXYScalingSquared
                val bigG = 2.0 * aCoeff * bCoeff * planetModel.inverseZScalingSquared
                val bigH = 2.0 * aCoeff * D * planetModel.inverseZScalingSquared
                val bigI = 2.0 * bCoeff * D * planetModel.inverseZScalingSquared
                val bigJ = D * D * planetModel.inverseZScalingSquared - cCoeff * cCoeff

                if (abs(bigJ) >= MINIMUM_RESOLUTION && bigJ > 0.0) {
                    if (abs(bigH) > abs(bigI)) {
                        val quadA =
                            bigE * bigI * bigI - bigG * bigH * bigI + bigF * bigH * bigH
                        val quadB = 4.0 * bigE * bigI * bigJ - 2.0 * bigG * bigH * bigJ
                        val quadC = 4.0 * bigE * bigJ * bigJ - bigJ * bigH * bigH

                        val sqrtClause = quadB * quadB - 4.0 * quadA * quadC
                        if (abs(sqrtClause) < MINIMUM_RESOLUTION_CUBED) {
                            val y0 = -quadB / (2.0 * quadA)
                            val x0 = (-2.0 * bigJ - bigI * y0) / bigH
                            val z0 = (-aCoeff * x0 - bCoeff * y0 - D) / cCoeff
                            addPoint(boundsInfo, bounds, GeoPoint(x0, y0, z0))
                        } else if (sqrtClause > 0.0) {
                            val sqrtResult = sqrt(sqrtClause)
                            val denom = 1.0 / (2.0 * quadA)
                            val hDenom = 1.0 / bigH
                            val cDenom = 1.0 / cCoeff
                            val y0a = (-quadB + sqrtResult) * denom
                            val y0b = (-quadB - sqrtResult) * denom
                            val x0a = (-2.0 * bigJ - bigI * y0a) * hDenom
                            val x0b = (-2.0 * bigJ - bigI * y0b) * hDenom
                            val z0a = (-aCoeff * x0a - bCoeff * y0a - D) * cDenom
                            val z0b = (-aCoeff * x0b - bCoeff * y0b - D) * cDenom
                            addPoint(boundsInfo, bounds, GeoPoint(x0a, y0a, z0a))
                            addPoint(boundsInfo, bounds, GeoPoint(x0b, y0b, z0b))
                        }
                    } else {
                        val quadA =
                            bigE * bigI * bigI - bigG * bigH * bigI + bigF * bigH * bigH
                        val quadB = 4.0 * bigF * bigH * bigJ - 2.0 * bigG * bigI * bigJ
                        val quadC = 4.0 * bigF * bigJ * bigJ - bigJ * bigI * bigI

                        val sqrtClause = quadB * quadB - 4.0 * quadA * quadC
                        if (abs(sqrtClause) < MINIMUM_RESOLUTION_CUBED) {
                            val x0 = -quadB / (2.0 * quadA)
                            val y0 = (-2.0 * bigJ - bigH * x0) / bigI
                            val z0 = (-aCoeff * x0 - bCoeff * y0 - D) / cCoeff
                            addPoint(boundsInfo, bounds, GeoPoint(x0, y0, z0))
                        } else if (sqrtClause > 0.0) {
                            val sqrtResult = sqrt(sqrtClause)
                            val denom = 1.0 / (2.0 * quadA)
                            val iDenom = 1.0 / bigI
                            val cDenom = 1.0 / cCoeff
                            val x0a = (-quadB + sqrtResult) * denom
                            val x0b = (-quadB - sqrtResult) * denom
                            val y0a = (-2.0 * bigJ - bigH * x0a) * iDenom
                            val y0b = (-2.0 * bigJ - bigH * x0b) * iDenom
                            val z0a = (-aCoeff * x0a - bCoeff * y0a - D) * cDenom
                            val z0b = (-aCoeff * x0b - bCoeff * y0b - D) * cDenom
                            addPoint(boundsInfo, bounds, GeoPoint(x0a, y0a, z0a))
                            addPoint(boundsInfo, bounds, GeoPoint(x0b, y0b, z0b))
                        }
                    }
                }
            }
        }
    }

    /**
     * Return `true` if this plane intersects [q] on [planetModel] within [bounds] and
     * [moreBounds], using [notablePoints] and [moreNotablePoints] when the planes are identical.
     */
    public fun intersects(
        planetModel: PlanetModel,
        q: Plane,
        notablePoints: Array<GeoPoint>,
        moreNotablePoints: Array<GeoPoint>,
        bounds: Array<out Membership?>,
        vararg moreBounds: Membership?,
    ): Boolean {
        if (isNumericallyIdentical(q)) {
            for (p in notablePoints) {
                if (meetsAllBounds(p, bounds, moreBounds)) {
                    return true
                }
            }
            for (p in moreNotablePoints) {
                if (meetsAllBounds(p, bounds, moreBounds)) {
                    return true
                }
            }
            return false
        }

        val lineVectorX = y * q.z - z * q.y
        val lineVectorY = z * q.x - x * q.z
        val lineVectorZ = x * q.y - y * q.x

        if (abs(lineVectorX) < MINIMUM_RESOLUTION &&
            abs(lineVectorY) < MINIMUM_RESOLUTION &&
            abs(lineVectorZ) < MINIMUM_RESOLUTION
        ) {
            return false
        }

        val x0: Double
        val y0: Double
        val z0: Double
        val denomYZ = this.y * q.z - this.z * q.y
        val denomXZ = this.x * q.z - this.z * q.x
        val denomXY = this.x * q.y - this.y * q.x
        if (abs(denomYZ) >= abs(denomXZ) && abs(denomYZ) >= abs(denomXY)) {
            if (abs(denomYZ) < MINIMUM_RESOLUTION_SQUARED) return false
            val denom = 1.0 / denomYZ
            x0 = 0.0
            y0 = (-this.D * q.z - this.z * -q.D) * denom
            z0 = (this.y * -q.D + this.D * q.y) * denom
        } else if (abs(denomXZ) >= abs(denomXY) && abs(denomXZ) >= abs(denomYZ)) {
            if (abs(denomXZ) < MINIMUM_RESOLUTION_SQUARED) return false
            val denom = 1.0 / denomXZ
            x0 = (-this.D * q.z - this.z * -q.D) * denom
            y0 = 0.0
            z0 = (this.x * -q.D + this.D * q.x) * denom
        } else {
            if (abs(denomXY) < MINIMUM_RESOLUTION_SQUARED) return false
            val denom = 1.0 / denomXY
            x0 = (-this.D * q.y - this.y * -q.D) * denom
            y0 = (this.x * -q.D + this.D * q.x) * denom
            z0 = 0.0
        }

        val bigA =
            lineVectorX * lineVectorX * planetModel.inverseXYScalingSquared +
                lineVectorY * lineVectorY * planetModel.inverseXYScalingSquared +
                lineVectorZ * lineVectorZ * planetModel.inverseZScalingSquared
        val bigB = 2.0 * (
            lineVectorX * x0 * planetModel.inverseXYScalingSquared +
                lineVectorY * y0 * planetModel.inverseXYScalingSquared +
                lineVectorZ * z0 * planetModel.inverseZScalingSquared
            )
        val bigC =
            x0 * x0 * planetModel.inverseXYScalingSquared +
                y0 * y0 * planetModel.inverseXYScalingSquared +
                z0 * z0 * planetModel.inverseZScalingSquared - 1.0

        val bSquaredMinus = bigB * bigB - 4.0 * bigA * bigC
        if (abs(bSquaredMinus) < MINIMUM_RESOLUTION_SQUARED) {
            val inverse2A = 1.0 / (2.0 * bigA)
            val t = -bigB * inverse2A
            val pointX = lineVectorX * t + x0
            val pointY = lineVectorY * t + y0
            val pointZ = lineVectorZ * t + z0
            return meetsAllBounds(pointX, pointY, pointZ, bounds, moreBounds)
        } else if (bSquaredMinus > 0.0) {
            val inverse2A = 1.0 / (2.0 * bigA)
            val sqrtTerm = sqrt(bSquaredMinus)
            val t1 = (-bigB + sqrtTerm) * inverse2A
            val t2 = (-bigB - sqrtTerm) * inverse2A
            val point1X = lineVectorX * t1 + x0
            val point1Y = lineVectorY * t1 + y0
            val point1Z = lineVectorZ * t1 + z0
            if (meetsAllBounds(point1X, point1Y, point1Z, bounds, moreBounds)) {
                return true
            }
            val point2X = lineVectorX * t2 + x0
            val point2Y = lineVectorY * t2 + y0
            val point2Z = lineVectorZ * t2 + z0
            return meetsAllBounds(point2X, point2Y, point2Z, bounds, moreBounds)
        } else {
            return false
        }
    }

    /**
     * Return `true` if this plane strictly crosses [q] at two surface points on [planetModel]
     * within [bounds] and [moreBounds].
     */
    public fun crosses(
        planetModel: PlanetModel,
        q: Plane,
        notablePoints: Array<GeoPoint>,
        moreNotablePoints: Array<GeoPoint>,
        bounds: Array<out Membership?>,
        vararg moreBounds: Membership?,
    ): Boolean {
        if (isNumericallyIdentical(q)) {
            for (p in notablePoints) {
                if (meetsAllBounds(p, bounds, moreBounds)) {
                    return true
                }
            }
            for (p in moreNotablePoints) {
                if (meetsAllBounds(p, bounds, moreBounds)) {
                    return true
                }
            }
            return false
        }

        val lineVectorX = y * q.z - z * q.y
        val lineVectorY = z * q.x - x * q.z
        val lineVectorZ = x * q.y - y * q.x

        if (abs(lineVectorX) < MINIMUM_RESOLUTION &&
            abs(lineVectorY) < MINIMUM_RESOLUTION &&
            abs(lineVectorZ) < MINIMUM_RESOLUTION
        ) {
            return false
        }

        val x0: Double
        val y0: Double
        val z0: Double
        val denomYZ = this.y * q.z - this.z * q.y
        val denomXZ = this.x * q.z - this.z * q.x
        val denomXY = this.x * q.y - this.y * q.x
        if (abs(denomYZ) >= abs(denomXZ) && abs(denomYZ) >= abs(denomXY)) {
            if (abs(denomYZ) < MINIMUM_RESOLUTION_SQUARED) return false
            val denom = 1.0 / denomYZ
            x0 = 0.0
            y0 = (-this.D * q.z - this.z * -q.D) * denom
            z0 = (this.y * -q.D + this.D * q.y) * denom
        } else if (abs(denomXZ) >= abs(denomXY) && abs(denomXZ) >= abs(denomYZ)) {
            if (abs(denomXZ) < MINIMUM_RESOLUTION_SQUARED) return false
            val denom = 1.0 / denomXZ
            x0 = (-this.D * q.z - this.z * -q.D) * denom
            y0 = 0.0
            z0 = (this.x * -q.D + this.D * q.x) * denom
        } else {
            if (abs(denomXY) < MINIMUM_RESOLUTION_SQUARED) return false
            val denom = 1.0 / denomXY
            x0 = (-this.D * q.y - this.y * -q.D) * denom
            y0 = (this.x * -q.D + this.D * q.x) * denom
            z0 = 0.0
        }

        val bigA =
            lineVectorX * lineVectorX * planetModel.inverseXYScalingSquared +
                lineVectorY * lineVectorY * planetModel.inverseXYScalingSquared +
                lineVectorZ * lineVectorZ * planetModel.inverseZScalingSquared
        val bigB = 2.0 * (
            lineVectorX * x0 * planetModel.inverseXYScalingSquared +
                lineVectorY * y0 * planetModel.inverseXYScalingSquared +
                lineVectorZ * z0 * planetModel.inverseZScalingSquared
            )
        val bigC =
            x0 * x0 * planetModel.inverseXYScalingSquared +
                y0 * y0 * planetModel.inverseXYScalingSquared +
                z0 * z0 * planetModel.inverseZScalingSquared - 1.0

        val bSquaredMinus = bigB * bigB - 4.0 * bigA * bigC
        if (abs(bSquaredMinus) < MINIMUM_RESOLUTION_SQUARED) {
            return false
        } else if (bSquaredMinus > 0.0) {
            val inverse2A = 1.0 / (2.0 * bigA)
            val sqrtTerm = sqrt(bSquaredMinus)
            val t1 = (-bigB + sqrtTerm) * inverse2A
            val t2 = (-bigB - sqrtTerm) * inverse2A
            val point1X = lineVectorX * t1 + x0
            val point1Y = lineVectorY * t1 + y0
            val point1Z = lineVectorZ * t1 + z0
            if (meetsAllBounds(point1X, point1Y, point1Z, bounds, moreBounds)) {
                return true
            }
            val point2X = lineVectorX * t2 + x0
            val point2Y = lineVectorY * t2 + y0
            val point2Z = lineVectorZ * t2 + z0
            return meetsAllBounds(point2X, point2Y, point2Z, bounds, moreBounds)
        } else {
            return false
        }
    }

    /**
     * Return `true` if this plane and [p] are close enough to parallel and coplanar that
     * intersection math becomes numerically unstable.
     */
    public fun isFunctionallyIdentical(p: Plane): Boolean {
        val cross1 = this.y * p.z - this.z * p.y
        val cross2 = this.z * p.x - this.x * p.z
        val cross3 = this.x * p.y - this.y * p.x
        if (cross1 * cross1 + cross2 * cross2 + cross3 * cross3 >= 5.0 * MINIMUM_RESOLUTION) {
            return false
        }
        val denom = 1.0 / (p.x * p.x + p.y * p.y + p.z * p.z)
        return evaluateIsZero(-p.x * p.D * denom, -p.y * p.D * denom, -p.z * p.D * denom)
    }

    /**
     * Return `true` if this plane and [p] represent the same plane within [MINIMUM_RESOLUTION].
     */
    public fun isNumericallyIdentical(p: Plane): Boolean {
        val cross1 = this.y * p.z - this.z * p.y
        val cross2 = this.z * p.x - this.x * p.z
        val cross3 = this.x * p.y - this.y * p.x
        if (cross1 * cross1 + cross2 * cross2 + cross3 * cross3 >= MINIMUM_RESOLUTION_SQUARED) {
            return false
        }
        val denom = 1.0 / (p.x * p.x + p.y * p.y + p.z * p.z)
        return evaluateIsZero(-p.x * p.D * denom, -p.y * p.D * denom, -p.z * p.D * denom)
    }

    /**
     * Locate zero, one, or two points on this origin-centered plane within [bounds] at
     * [arcDistanceValue] radians from [startPoint].
     */
    public fun findArcDistancePoints(
        planetModel: PlanetModel,
        arcDistanceValue: Double,
        startPoint: GeoPoint,
        vararg bounds: Membership,
    ): Array<GeoPoint> {
        if (abs(D) >= MINIMUM_RESOLUTION) {
            throw IllegalStateException(
                "Can't find arc distance using plane that doesn't go through origin",
            )
        }
        if (!evaluateIsZero(startPoint)) {
            throw IllegalArgumentException("Start point is not on plane")
        }

        val azimuthMagnitude = sqrt(this.x * this.x + this.y * this.y)
        val cosPlaneAltitude = this.z
        val sinPlaneAltitude = azimuthMagnitude
        val cosPlaneAzimuth = this.x / azimuthMagnitude
        val sinPlaneAzimuth = this.y / azimuthMagnitude

        val x0 = startPoint.x
        val y0 = startPoint.y
        val z0 = startPoint.z

        val x1 = x0 * cosPlaneAzimuth + y0 * sinPlaneAzimuth
        val y1 = -x0 * sinPlaneAzimuth + y0 * cosPlaneAzimuth
        val z1 = z0

        val x2 = x1 * cosPlaneAltitude - z1 * sinPlaneAltitude
        val y2 = y1

        val startAngle = atan2(y2, x2)
        val point1Angle = startAngle + arcDistanceValue
        val point2Angle = startAngle - arcDistanceValue

        val point1x2 = cos(point1Angle)
        val point1y2 = sin(point1Angle)
        val point2x2 = cos(point2Angle)
        val point2y2 = sin(point2Angle)

        val point1x1 = point1x2 * cosPlaneAltitude
        val point1y1 = point1y2
        val point1z1 = -point1x2 * sinPlaneAltitude

        val point2x1 = point2x2 * cosPlaneAltitude
        val point2y1 = point2y2
        val point2z1 = -point2x2 * sinPlaneAltitude

        val point1x0 = point1x1 * cosPlaneAzimuth - point1y1 * sinPlaneAzimuth
        val point1y0 = point1x1 * sinPlaneAzimuth + point1y1 * cosPlaneAzimuth
        val point1z0 = point1z1

        val point2x0 = point2x1 * cosPlaneAzimuth - point2y1 * sinPlaneAzimuth
        val point2y0 = point2x1 * sinPlaneAzimuth + point2y1 * cosPlaneAzimuth
        val point2z0 = point2z1

        val point1 = planetModel.createSurfacePoint(point1x0, point1y0, point1z0)
        val point2 = planetModel.createSurfacePoint(point2x0, point2y0, point2z0)

        val isPoint1Inside = meetsAllBounds(point1, bounds)
        val isPoint2Inside = meetsAllBounds(point2, bounds)
        return when {
            isPoint1Inside && isPoint2Inside -> arrayOf(point1, point2)
            isPoint1Inside -> arrayOf(point1)
            isPoint2Inside -> arrayOf(point2)
            else -> NO_POINTS
        }
    }

    /**
     * Find an arbitrary sample intersection point between this plane, [q], and [planetModel], or
     * `null` if none exists.
     */
    public fun getSampleIntersectionPoint(planetModel: PlanetModel, q: Plane): GeoPoint? {
        val intersections = findIntersections(planetModel, q, NO_BOUNDS, NO_BOUNDS)
        return if (intersections.isEmpty()) null else intersections[0]
    }

    override fun toString(): String = "[A=$x, B=$y; C=$z; D=$D]"

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        if (other !is Plane) return false
        return other.D == D
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        val temp = D.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        return result
    }

    public companion object {
        /** Shared empty [GeoPoint] array. */
        @JvmField public val NO_POINTS: Array<GeoPoint> = emptyArray()

        /** Shared empty [Membership] array. */
        @JvmField public val NO_BOUNDS: Array<Membership> = emptyArray()

        /** Vertical plane normal to the Y axis (`y = 0`). */
        @JvmField public val normalYPlane: Plane = Plane(0.0, 1.0, 0.0, 0.0)

        /** Vertical plane normal to the X axis (`x = 0`). */
        @JvmField public val normalXPlane: Plane = Plane(1.0, 0.0, 0.0, 0.0)

        /** Horizontal equatorial plane normal to the Z axis (`z = 0`). */
        @JvmField public val normalZPlane: Plane = Plane(0.0, 0.0, 1.0, 0.0)

        /**
         * Given origin-centered [plane] and point [m] on that plane, construct a perpendicular
         * plane passing through [m] and the origin.
         */
        public fun constructPerpendicularCenterPlaneOnePoint(plane: Plane, m: Vector): Plane {
            val a0 = plane.x
            val b0 = plane.y
            val c0 = plane.z

            val a1Denom = c0 * m.y - b0 * m.z
            val b1Denom = c0 * m.x - a0 * m.z
            val c1Denom = b0 * m.x - a0 * m.y

            val a1: Double
            val b1: Double
            val c1: Double

            if (abs(a1Denom) >= abs(b1Denom) && abs(a1Denom) >= abs(c1Denom)) {
                a1 = 1.0
                if (abs(m.y) >= abs(m.z)) {
                    c1 = (b0 * m.x - a0 * m.y) / a1Denom
                    b1 = (-m.x - c1 * m.z) / m.y
                } else {
                    b1 = (a0 * m.z - c0 * m.x) / a1Denom
                    c1 = (-m.x - b1 * m.y) / m.z
                }
            } else if (abs(b1Denom) >= abs(a1Denom) && abs(b1Denom) >= abs(c1Denom)) {
                b1 = 1.0
                if (abs(m.x) >= abs(m.z)) {
                    c1 = (a0 * m.y - b0 * m.x) / b1Denom
                    a1 = (-m.y - c1 * m.z) / m.x
                } else {
                    a1 = (b0 * m.z - c0 * m.y) / b1Denom
                    c1 = (-m.y - a1 * m.x) / m.z
                }
            } else if (abs(c1Denom) >= abs(a1Denom) && abs(c1Denom) >= abs(b1Denom)) {
                c1 = 1.0
                if (abs(m.x) >= abs(m.y)) {
                    b1 = (a0 * m.z - c0 * m.x) / c1Denom
                    a1 = (-m.z - b1 * m.y) / m.x
                } else {
                    a1 = (c0 * m.y - b0 * m.z) / c1Denom
                    b1 = (-m.z - a1 * m.x) / m.y
                }
            } else {
                throw IllegalArgumentException("Cannot find perpendicular plane as requested")
            }

            val normFactor = 1.0 / sqrt(a1 * a1 + b1 * b1 + c1 * c1)
            val v = Vector(a1 * normFactor, b1 * normFactor, c1 * normFactor)
            return Plane(v, -(v.x * m.x + v.y * m.y + v.z * m.z))
        }

        /**
         * Given two points [m] and [n], find a plane passing through both that is perpendicular to
         * the great-circle plane through [m], [n], and the origin.
         */
        public fun constructPerpendicularCenterPlaneTwoPoints(m: Vector, n: Vector): Plane {
            val centerPlane = Plane(m, n)
            val a0 = centerPlane.x
            val b0 = centerPlane.y
            val c0 = centerPlane.z

            val xDiff = m.x - n.x
            val yDiff = m.y - n.y
            val zDiff = m.z - n.z

            if (xDiff * xDiff + yDiff * yDiff + zDiff * zDiff < MINIMUM_RESOLUTION_SQUARED) {
                throw IllegalArgumentException("Chosen points are numerically identical")
            }

            val a1: Double
            val b1: Double
            val c1: Double
            val a1Choice = c0 * yDiff - b0 * zDiff
            val b1Choice = c0 * xDiff - a0 * zDiff
            val c1Choice = b0 * xDiff - a0 * yDiff

            if (abs(a1Choice) >= abs(b1Choice) && abs(a1Choice) >= abs(c1Choice)) {
                a1 = 1.0
                if (abs(yDiff) >= abs(zDiff)) {
                    c1 = (b0 * xDiff - a0 * yDiff) / a1Choice
                    b1 = (-c1 * zDiff - xDiff) / yDiff
                } else {
                    b1 = (a0 * zDiff - c0 * xDiff) / a1Choice
                    c1 = (-b1 * yDiff - xDiff) / zDiff
                }
            } else if (abs(b1Choice) >= abs(a1Choice) && abs(b1Choice) >= abs(c1Choice)) {
                b1 = 1.0
                if (abs(xDiff) >= abs(zDiff)) {
                    c1 = (a0 * yDiff - b0 * xDiff) / b1Choice
                    a1 = (-c1 * zDiff - yDiff) / xDiff
                } else {
                    a1 = (b0 * zDiff - c0 * yDiff) / b1Choice
                    c1 = (-a1 * xDiff - yDiff) / zDiff
                }
            } else if (abs(c1Choice) >= abs(a1Choice) && abs(c1Choice) >= abs(b1Choice)) {
                c1 = 1.0
                if (abs(xDiff) >= abs(yDiff)) {
                    b1 = (a0 * zDiff - c0 * xDiff) / c1Choice
                    a1 = (-b1 * yDiff - zDiff) / xDiff
                } else {
                    a1 = (c0 * yDiff - b0 * zDiff) / c1Choice
                    b1 = (-a1 * xDiff - zDiff) / yDiff
                }
            } else {
                throw IllegalArgumentException("Equation appears to be unsolveable")
            }

            val normFactor = 1.0 / sqrt(a1 * a1 + b1 * b1 + c1 * c1)
            val v = Vector(a1 * normFactor, b1 * normFactor, c1 * normFactor)
            return Plane(v, -(v.x * m.x + v.y * m.y + v.z * m.z))
        }

        /**
         * Construct the most accurate normalized plane through an x-y point and the Z axis from
         * [planePoints], or `null` if none suffice.
         */
        public fun constructNormalizedZPlane(vararg planePoints: Vector): Plane? {
            var bestDistance = 0.0
            var bestPoint: Vector? = null
            for (point in planePoints) {
                val pointDist = point.x * point.x + point.y * point.y
                if (pointDist > bestDistance) {
                    bestDistance = pointDist
                    bestPoint = point
                }
            }
            val chosen = bestPoint ?: return null
            return constructNormalizedZPlane(chosen.x, chosen.y)
        }

        /**
         * Construct the most accurate normalized plane through an x-z point and the Y axis from
         * [planePoints], or `null` if none suffice.
         */
        public fun constructNormalizedYPlane(vararg planePoints: Vector): Plane? {
            var bestDistance = 0.0
            var bestPoint: Vector? = null
            for (point in planePoints) {
                val pointDist = point.x * point.x + point.z * point.z
                if (pointDist > bestDistance) {
                    bestDistance = pointDist
                    bestPoint = point
                }
            }
            val chosen = bestPoint ?: return null
            return constructNormalizedYPlane(chosen.x, chosen.z, 0.0)
        }

        /**
         * Construct the most accurate normalized plane through a y-z point and the X axis from
         * [planePoints], or `null` if none suffice.
         */
        public fun constructNormalizedXPlane(vararg planePoints: Vector): Plane? {
            var bestDistance = 0.0
            var bestPoint: Vector? = null
            for (point in planePoints) {
                val pointDist = point.y * point.y + point.z * point.z
                if (pointDist > bestDistance) {
                    bestDistance = pointDist
                    bestPoint = point
                }
            }
            val chosen = bestPoint ?: return null
            return constructNormalizedXPlane(chosen.y, chosen.z, 0.0)
        }

        /** Construct a normalized plane through `(x, y, 0)` and the Z axis, or `null` near `(0, 0)`. */
        public fun constructNormalizedZPlane(x: Double, y: Double): Plane? {
            if (abs(x) < MINIMUM_RESOLUTION && abs(y) < MINIMUM_RESOLUTION) return null
            val denom = 1.0 / sqrt(x * x + y * y)
            return Plane(y * denom, -x * denom, 0.0, 0.0)
        }

        /** Construct a normalized plane parallel to the Y axis with offset [dValue], or `null`. */
        public fun constructNormalizedYPlane(x: Double, z: Double, dValue: Double): Plane? {
            if (abs(x) < MINIMUM_RESOLUTION && abs(z) < MINIMUM_RESOLUTION) return null
            val denom = 1.0 / sqrt(x * x + z * z)
            return Plane(z * denom, 0.0, -x * denom, dValue)
        }

        /** Construct a normalized plane parallel to the X axis with offset [dValue], or `null`. */
        public fun constructNormalizedXPlane(y: Double, z: Double, dValue: Double): Plane? {
            if (abs(y) < MINIMUM_RESOLUTION && abs(z) < MINIMUM_RESOLUTION) return null
            val denom = 1.0 / sqrt(y * y + z * z)
            return Plane(0.0, z * denom, -y * denom, dValue)
        }

        /** Return `true` if [a], [b], and [c] are coplanar through the origin. */
        public fun arePointsCoplanar(a: GeoPoint, b: GeoPoint, c: GeoPoint): Boolean =
            crossProductEvaluateIsZero(a, b, c) ||
                crossProductEvaluateIsZero(a, c, b) ||
                crossProductEvaluateIsZero(b, c, a)

        /** Translate and rotate [start] into the local coordinate frame of an interpolation plane. */
        protected fun modify(
            start: GeoPoint,
            transX: Double,
            transY: Double,
            transZ: Double,
            sinRA: Double,
            cosRA: Double,
            sinHA: Double,
            cosHA: Double,
        ): Vector = start.translate(transX, transY, transZ).rotateXY(sinRA, cosRA).rotateXZ(sinHA, cosHA)

        /** Transform [point] from local plane space back onto [planetModel]'s surface. */
        protected fun reverseModify(
            planetModel: PlanetModel,
            point: Vector,
            transX: Double,
            transY: Double,
            transZ: Double,
            sinRA: Double,
            cosRA: Double,
            sinHA: Double,
            cosHA: Double,
        ): GeoPoint {
            val result = point.rotateXZ(-sinHA, cosHA).rotateXY(-sinRA, cosRA)
                .translate(-transX, -transY, -transZ)
            return planetModel.createSurfacePoint(result.x, result.y, result.z)
        }

        private fun recordLineBounds(
            planetModel: PlanetModel,
            boundsInfo: Bounds,
            lineVectorX: Double,
            lineVectorY: Double,
            lineVectorZ: Double,
            x0: Double,
            y0: Double,
            z0: Double,
            bounds: Array<out Membership?>,
        ) {
            val bigA =
                lineVectorX * lineVectorX * planetModel.inverseXYScalingSquared +
                    lineVectorY * lineVectorY * planetModel.inverseXYScalingSquared +
                    lineVectorZ * lineVectorZ * planetModel.inverseZScalingSquared
            val bigB = 2.0 * (
                lineVectorX * x0 * planetModel.inverseXYScalingSquared +
                    lineVectorY * y0 * planetModel.inverseXYScalingSquared +
                    lineVectorZ * z0 * planetModel.inverseZScalingSquared
                )
            val bigC =
                x0 * x0 * planetModel.inverseXYScalingSquared +
                    y0 * y0 * planetModel.inverseXYScalingSquared +
                    z0 * z0 * planetModel.inverseZScalingSquared - 1.0

            val bSquaredMinus = bigB * bigB - 4.0 * bigA * bigC
            if (abs(bSquaredMinus) < MINIMUM_RESOLUTION_SQUARED) {
                val inverse2A = 1.0 / (2.0 * bigA)
                val t = -bigB * inverse2A
                val pointX = lineVectorX * t + x0
                val pointY = lineVectorY * t + y0
                val pointZ = lineVectorZ * t + z0
                if (meetsAllBounds(pointX, pointY, pointZ, bounds)) {
                    boundsInfo.addPoint(GeoPoint(pointX, pointY, pointZ))
                }
            } else if (bSquaredMinus > 0.0) {
                val inverse2A = 1.0 / (2.0 * bigA)
                val sqrtTerm = sqrt(bSquaredMinus)
                val t1 = (-bigB + sqrtTerm) * inverse2A
                val t2 = (-bigB - sqrtTerm) * inverse2A
                val point1X = lineVectorX * t1 + x0
                val point1Y = lineVectorY * t1 + y0
                val point1Z = lineVectorZ * t1 + z0
                val point2X = lineVectorX * t2 + x0
                val point2Y = lineVectorY * t2 + y0
                val point2Z = lineVectorZ * t2 + z0
                if (meetsAllBounds(point1X, point1Y, point1Z, bounds)) {
                    boundsInfo.addPoint(GeoPoint(point1X, point1Y, point1Z))
                }
                if (meetsAllBounds(point2X, point2Y, point2Z, bounds)) {
                    boundsInfo.addPoint(GeoPoint(point2X, point2Y, point2Z))
                }
            } else {
                boundsInfo.noBound(planetModel)
            }
        }

        private fun addPoint(
            boundsInfo: Bounds,
            bounds: Array<out Membership?>,
            point: GeoPoint,
        ) {
            for (bound in bounds) {
                if (bound != null && !bound.isWithin(point)) {
                    return
                }
            }
            boundsInfo.addPoint(point)
        }

        private fun meetsAllBounds(p: Vector, bounds: Array<out Membership?>): Boolean =
            meetsAllBounds(p.x, p.y, p.z, bounds)

        private fun meetsAllBounds(
            x: Double,
            y: Double,
            z: Double,
            bounds: Array<out Membership?>,
        ): Boolean {
            for (bound in bounds) {
                if (bound != null && !bound.isWithin(x, y, z)) {
                    return false
                }
            }
            return true
        }

        private fun meetsAllBounds(
            p: Vector,
            bounds: Array<out Membership?>,
            moreBounds: Array<out Membership?>,
        ): Boolean = meetsAllBounds(p.x, p.y, p.z, bounds, moreBounds)

        private fun meetsAllBounds(
            x: Double,
            y: Double,
            z: Double,
            bounds: Array<out Membership?>,
            moreBounds: Array<out Membership?>,
        ): Boolean = meetsAllBounds(x, y, z, bounds) && meetsAllBounds(x, y, z, moreBounds)
    }
}

/**
 * Combination of a [Plane] and a [sigNum] sign indicating which half-space constitutes "inside".
 */
public open class SidedPlane : Plane, Membership {
    /** Expected sign (`1.0` or `-1.0`) for points strictly on the inside of this plane. */
    @JvmField public val sigNum: Double

    /** Construct a [SidedPlane] identical to [sidedPlane] with reversed orientation. */
    public constructor(sidedPlane: SidedPlane) : super(sidedPlane, sidedPlane.D) {
        this.sigNum = -sidedPlane.sigNum
    }

    /** Construct a sided great-circle plane through [a] and [b] with `(pX, pY, pZ)` inside. */
    public constructor(
        pX: Double,
        pY: Double,
        pZ: Double,
        a: Vector,
        b: Vector,
    ) : super(a, b) {
        this.sigNum = sign(evaluate(pX, pY, pZ))
        if (sigNum == 0.0) {
            throw IllegalArgumentException(
                "Cannot determine sidedness because check point is on plane.",
            )
        }
    }

    /** Construct a sided great-circle plane through [a] and [b] with [p] inside. */
    public constructor(p: Vector, a: Vector, b: Vector) : super(a, b) {
        this.sigNum = sign(evaluate(p))
        if (sigNum == 0.0) {
            throw IllegalArgumentException(
                "Cannot determine sidedness because check point is on plane.",
            )
        }
    }

    /** Construct a sided great-circle plane through [a] and [b] choosing `sigNum = 1.0`. */
    public constructor(a: Vector, b: Vector) : super(a, b) {
        this.sigNum = 1.0
    }

    /** Construct a sided great-circle plane through [a] and `(bx, by, bz)` with [p] inside. */
    public constructor(
        p: Vector,
        a: Vector,
        bx: Double,
        by: Double,
        bz: Double,
    ) : super(a, bx, by, bz) {
        this.sigNum = sign(evaluate(p))
        if (sigNum == 0.0) {
            throw IllegalArgumentException(
                "Cannot determine sidedness because check point is on plane.",
            )
        }
    }

    /** Construct a sided great-circle plane choosing whether [p] is inside ([onSide]) or outside. */
    public constructor(p: Vector, onSide: Boolean, a: Vector, b: Vector) : super(a, b) {
        val rawSign = sign(evaluate(p))
        this.sigNum = if (onSide) rawSign else -rawSign
        if (sigNum == 0.0) {
            throw IllegalArgumentException(
                "Cannot determine sidedness because check point is on plane.",
            )
        }
    }

    /** Construct a horizontal sided plane on [planetModel] at [sinLat] with [p] inside. */
    public constructor(p: Vector, planetModel: PlanetModel, sinLat: Double) :
        super(planetModel, sinLat) {
        this.sigNum = sign(evaluate(p))
        if (sigNum == 0.0) {
            throw IllegalArgumentException(
                "Cannot determine sidedness because check point is on plane.",
            )
        }
    }

    /** Construct a vertical sided plane through the Z axis and `(x, y, 0)` with [p] inside. */
    public constructor(p: Vector, x: Double, y: Double) : super(x, y) {
        this.sigNum = sign(evaluate(p))
        if (sigNum == 0.0) {
            throw IllegalArgumentException(
                "Cannot determine sidedness because check point is on plane.",
            )
        }
    }

    /** Construct a sided plane with normal `(vX, vY, vZ)` and offset [d] with [p] inside. */
    public constructor(
        p: Vector,
        vX: Double,
        vY: Double,
        vZ: Double,
        d: Double,
    ) : super(vX, vY, vZ, d) {
        this.sigNum = sign(evaluate(p))
        if (sigNum == 0.0) {
            throw IllegalArgumentException(
                "Cannot determine sidedness because check point is on plane.",
            )
        }
    }

    /** Construct a sided plane with normal [v] and offset [d] with [p] inside. */
    public constructor(p: Vector, v: Vector, d: Double) : super(v, d) {
        this.sigNum = sign(evaluate(p))
        if (sigNum == 0.0) {
            throw IllegalArgumentException(
                "Cannot determine sidedness because check point is on plane.",
            )
        }
    }

    /** Construct a sided plane with normal [v] and offset [d] with `(pX, pY, pZ)` inside. */
    public constructor(
        pX: Double,
        pY: Double,
        pZ: Double,
        v: Vector,
        d: Double,
    ) : super(v, d) {
        this.sigNum = sign(evaluate(pX, pY, pZ))
        if (sigNum == 0.0) {
            throw IllegalArgumentException(
                "Cannot determine sidedness because check point is on plane.",
            )
        }
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean {
        val evalResult = evaluate(x, y, z)
        if (abs(evalResult) < MINIMUM_RESOLUTION) {
            return true
        }
        return sign(evalResult) == sigNum
    }

    /** Return `true` if [v] is strictly on the inside half-space (zero tolerance). */
    public fun strictlyWithin(v: Vector): Boolean = strictlyWithin(v.x, v.y, v.z)

    /** Return `true` if `(x, y, z)` is strictly on the inside half-space (zero tolerance). */
    public fun strictlyWithin(x: Double, y: Double, z: Double): Boolean {
        val evalResult = evaluate(x, y, z)
        val evalSign = sign(evalResult)
        return evalSign == 0.0 || evalSign == sigNum
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SidedPlane) return false
        if (!super.equals(other)) return false
        return other.sigNum.compareTo(sigNum) == 0
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        val temp = sigNum.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        return result
    }

    override fun toString(): String = "[A=$x, B=$y, C=$z, D=$D, side=$sigNum]"

    public companion object {
        /**
         * Construct a sided plane passing through [point1] and [point2], perpendicular to
         * [normalVector], with [insidePoint] on the inside, or `null` if [insidePoint] lies on it.
         */
        public fun constructNormalizedPerpendicularSidedPlane(
            insidePoint: Vector,
            normalVector: Vector,
            point1: Vector,
            point2: Vector,
        ): SidedPlane? {
            val pointsVector =
                Vector(point1.x - point2.x, point1.y - point2.y, point1.z - point2.z)
            val newNormalVector = Vector(normalVector, pointsVector)
            return try {
                SidedPlane(insidePoint, newNormalVector, -newNormalVector.dotProduct(point1))
            } catch (_: IllegalArgumentException) {
                null
            }
        }

        /**
         * Construct a sided plane through [upperPoint] and [lowerPoint] perpendicular to their
         * origin plane, with [insidePoint] on the inside.
         */
        public fun constructSidedPlaneFromTwoPoints(
            insidePoint: Vector,
            upperPoint: Vector,
            lowerPoint: Vector,
        ): SidedPlane {
            val plane = constructPerpendicularCenterPlaneTwoPoints(upperPoint, lowerPoint)
            return SidedPlane(insidePoint, plane.x, plane.y, plane.z, plane.D)
        }

        /**
         * Construct a sided plane through [intersectionPoint] and the origin perpendicular to
         * [plane], with [insidePoint] on the inside.
         */
        public fun constructSidedPlaneFromOnePoint(
            insidePoint: Vector,
            plane: Plane,
            intersectionPoint: Vector,
        ): SidedPlane {
            val newPlane = constructPerpendicularCenterPlaneOnePoint(plane, intersectionPoint)
            return SidedPlane(insidePoint, newPlane.x, newPlane.y, newPlane.z, newPlane.D)
        }

        /** Construct a normalized sided plane passing through [point1], [point2], and [point3]. */
        public fun constructNormalizedThreePointSidedPlane(
            insidePoint: Vector,
            point1: Vector,
            point2: Vector,
            point3: Vector,
        ): SidedPlane? {
            var rval: SidedPlane? = null
            try {
                val planeNormal = Vector(
                    point1.x - point2.x,
                    point1.y - point2.y,
                    point1.z - point2.z,
                    point2.x - point3.x,
                    point2.y - point3.y,
                    point2.z - point3.z,
                )
                rval = SidedPlane(insidePoint, planeNormal, -planeNormal.dotProduct(point2))
            } catch (_: IllegalArgumentException) {
            }

            if (rval == null) {
                try {
                    val planeNormal = Vector(
                        point1.x - point3.x,
                        point1.y - point3.y,
                        point1.z - point3.z,
                        point3.x - point2.x,
                        point3.y - point2.y,
                        point3.z - point2.z,
                    )
                    rval = SidedPlane(insidePoint, planeNormal, -planeNormal.dotProduct(point3))
                } catch (_: IllegalArgumentException) {
                }
            }

            if (rval == null) {
                try {
                    val planeNormal = Vector(
                        point3.x - point1.x,
                        point3.y - point1.y,
                        point3.z - point1.z,
                        point1.x - point2.x,
                        point1.y - point2.y,
                        point1.z - point2.z,
                    )
                    rval = SidedPlane(insidePoint, planeNormal, -planeNormal.dotProduct(point1))
                } catch (_: IllegalArgumentException) {
                }
            }
            return rval
        }
    }
}
