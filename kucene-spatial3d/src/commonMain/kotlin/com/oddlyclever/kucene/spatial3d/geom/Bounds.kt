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

import kotlin.math.PI

/**
 * Accumulator interface for shape coordinate bounds (Cartesian XYZ or geodetic lat/lon).
 */
public interface Bounds {
    /**
     * Add a general [plane] intersected with the planet surface and constrained by [bounds].
     */
    public fun addPlane(
        planetModel: PlanetModel,
        plane: Plane,
        vararg bounds: Membership,
    ): Bounds

    /**
     * Add a horizontal constant-latitude plane at [latitude] constrained by [bounds].
     */
    public fun addHorizontalPlane(
        planetModel: PlanetModel,
        latitude: Double,
        horizontalPlane: Plane,
        vararg bounds: Membership,
    ): Bounds

    /**
     * Add a vertical constant-longitude plane at [longitude] constrained by [bounds].
     */
    public fun addVerticalPlane(
        planetModel: PlanetModel,
        longitude: Double,
        verticalPlane: Plane,
        vararg bounds: Membership,
    ): Bounds

    /**
     * Add the intersection of [plane1] and [plane2] constrained by [bounds], accounting for plane
     * numerical tolerance envelopes.
     */
    public fun addIntersection(
        planetModel: PlanetModel,
        plane1: Plane,
        plane2: Plane,
        vararg bounds: Membership,
    ): Bounds

    /** Add a single surface [point] to these bounds. */
    public fun addPoint(point: GeoPoint): Bounds

    /** Add the X coordinate of [point] to these bounds. */
    public fun addXValue(point: GeoPoint): Bounds

    /** Add the Y coordinate of [point] to these bounds. */
    public fun addYValue(point: GeoPoint): Bounds

    /** Add the Z coordinate of [point] to these bounds. */
    public fun addZValue(point: GeoPoint): Bounds

    /** Signal that the bounded shape spans more than pi radians in longitude. */
    public fun isWide(): Bounds

    /** Signal that no longitude bound exists. */
    public fun noLongitudeBound(): Bounds

    /** Signal that no upper latitude bound exists. */
    public fun noTopLatitudeBound(): Bounds

    /** Signal that no lower latitude bound exists. */
    public fun noBottomLatitudeBound(): Bounds

    /** Signal that the shape is unbounded except by the limits of [planetModel]. */
    public fun noBound(planetModel: PlanetModel): Bounds
}

/**
 * Accumulator for axis-aligned 3D Cartesian `(minX..maxX, minY..maxY, minZ..maxZ)` bounds.
 */
public class XYZBounds : Bounds {
    private var minX: Double? = null
    private var maxX: Double? = null
    private var minY: Double? = null
    private var maxY: Double? = null
    private var minZ: Double? = null
    private var maxZ: Double? = null

    /** Minimum X value, or `null` if unset. */
    public fun getMinimumX(): Double? = minX

    /** Maximum X value, or `null` if unset. */
    public fun getMaximumX(): Double? = maxX

    /** Minimum Y value, or `null` if unset. */
    public fun getMinimumY(): Double? = minY

    /** Maximum Y value, or `null` if unset. */
    public fun getMaximumY(): Double? = maxY

    /** Minimum Z value, or `null` if unset. */
    public fun getMinimumZ(): Double? = minZ

    /** Maximum Z value, or `null` if unset. */
    public fun getMaximumZ(): Double? = maxZ

    /** Return `true` if `minX` has already reached [planetModel]'s minimum X extent. */
    public fun isSmallestMinX(planetModel: PlanetModel): Boolean {
        val v = minX ?: return false
        return v - planetModel.getMinimumXValue() < Vector.MINIMUM_RESOLUTION
    }

    /** Return `true` if `maxX` has already reached [planetModel]'s maximum X extent. */
    public fun isLargestMaxX(planetModel: PlanetModel): Boolean {
        val v = maxX ?: return false
        return planetModel.getMaximumXValue() - v < Vector.MINIMUM_RESOLUTION
    }

    /** Return `true` if `minY` has already reached [planetModel]'s minimum Y extent. */
    public fun isSmallestMinY(planetModel: PlanetModel): Boolean {
        val v = minY ?: return false
        return v - planetModel.getMinimumYValue() < Vector.MINIMUM_RESOLUTION
    }

    /** Return `true` if `maxY` has already reached [planetModel]'s maximum Y extent. */
    public fun isLargestMaxY(planetModel: PlanetModel): Boolean {
        val v = maxY ?: return false
        return planetModel.getMaximumYValue() - v < Vector.MINIMUM_RESOLUTION
    }

    /** Return `true` if `minZ` has already reached [planetModel]'s minimum Z extent. */
    public fun isSmallestMinZ(planetModel: PlanetModel): Boolean {
        val v = minZ ?: return false
        return v - planetModel.getMinimumZValue() < Vector.MINIMUM_RESOLUTION
    }

    /** Return `true` if `maxZ` has already reached [planetModel]'s maximum Z extent. */
    public fun isLargestMaxZ(planetModel: PlanetModel): Boolean {
        val v = maxZ ?: return false
        return planetModel.getMaximumZValue() - v < Vector.MINIMUM_RESOLUTION
    }

    /** Return `true` if [bounds] overlaps this [XYZBounds] box. */
    public fun overlaps(bounds: XYZBounds): Boolean =
        isCornerInside(this, bounds) || isCornerInside(bounds, this)

    /**
     * Expand the passed-in [bounds] object to include all extents currently recorded in `this`.
     */
    public fun addBounds(bounds: XYZBounds) {
        val curMaxX = maxX
        if (curMaxX != null && (bounds.maxX == null || curMaxX > bounds.maxX!!)) {
            bounds.maxX = curMaxX
        }
        val curMinX = minX
        if (curMinX != null && (bounds.minX == null || curMinX < bounds.minX!!)) {
            bounds.minX = curMinX
        }
        val curMaxY = maxY
        if (curMaxY != null && (bounds.maxY == null || curMaxY > bounds.maxY!!)) {
            bounds.maxY = curMaxY
        }
        val curMinY = minY
        if (curMinY != null && (bounds.minY == null || curMinY < bounds.minY!!)) {
            bounds.minY = curMinY
        }
        val curMaxZ = maxZ
        if (curMaxZ != null && (bounds.maxZ == null || curMaxZ > bounds.maxZ!!)) {
            bounds.maxZ = curMaxZ
        }
        val curMinZ = minZ
        if (curMinZ != null && (bounds.minZ == null || curMinZ < bounds.minZ!!)) {
            bounds.minZ = curMinZ
        }
    }

    override fun addPlane(
        planetModel: PlanetModel,
        plane: Plane,
        vararg bounds: Membership,
    ): Bounds {
        plane.recordBounds(planetModel, this, *bounds)
        return this
    }

    override fun addHorizontalPlane(
        planetModel: PlanetModel,
        latitude: Double,
        horizontalPlane: Plane,
        vararg bounds: Membership,
    ): Bounds = addPlane(planetModel, horizontalPlane, *bounds)

    override fun addVerticalPlane(
        planetModel: PlanetModel,
        longitude: Double,
        verticalPlane: Plane,
        vararg bounds: Membership,
    ): Bounds = addPlane(planetModel, verticalPlane, *bounds)

    override fun addXValue(point: GeoPoint): Bounds = addXValue(point.x)

    /** Add a specific X coordinate value [x] expanded by [FUDGE_FACTOR]. */
    public fun addXValue(x: Double): Bounds {
        val small = x - FUDGE_FACTOR
        if (minX == null || minX!! > small) {
            minX = small
        }
        val large = x + FUDGE_FACTOR
        if (maxX == null || maxX!! < large) {
            maxX = large
        }
        return this
    }

    override fun addYValue(point: GeoPoint): Bounds = addYValue(point.y)

    /** Add a specific Y coordinate value [y] expanded by [FUDGE_FACTOR]. */
    public fun addYValue(y: Double): Bounds {
        val small = y - FUDGE_FACTOR
        if (minY == null || minY!! > small) {
            minY = small
        }
        val large = y + FUDGE_FACTOR
        if (maxY == null || maxY!! < large) {
            maxY = large
        }
        return this
    }

    override fun addZValue(point: GeoPoint): Bounds = addZValue(point.z)

    /** Add a specific Z coordinate value [z] expanded by [FUDGE_FACTOR]. */
    public fun addZValue(z: Double): Bounds {
        val small = z - FUDGE_FACTOR
        if (minZ == null || minZ!! > small) {
            minZ = small
        }
        val large = z + FUDGE_FACTOR
        if (maxZ == null || maxZ!! < large) {
            maxZ = large
        }
        return this
    }

    override fun addIntersection(
        planetModel: PlanetModel,
        plane1: Plane,
        plane2: Plane,
        vararg bounds: Membership,
    ): Bounds {
        plane1.recordBounds(planetModel, this, plane2, *bounds)
        return this
    }

    override fun addPoint(point: GeoPoint): Bounds =
        addXValue(point).addYValue(point).addZValue(point)

    override fun isWide(): Bounds = this

    override fun noLongitudeBound(): Bounds = this

    override fun noTopLatitudeBound(): Bounds = this

    override fun noBottomLatitudeBound(): Bounds = this

    override fun noBound(planetModel: PlanetModel): Bounds {
        minX = planetModel.getMinimumXValue()
        maxX = planetModel.getMaximumXValue()
        minY = planetModel.getMinimumYValue()
        maxY = planetModel.getMaximumYValue()
        minZ = planetModel.getMinimumZValue()
        maxZ = planetModel.getMaximumZValue()
        return this
    }

    /** Return `true` if [v] falls inside these bounds. */
    public fun isWithin(v: Vector): Boolean = isWithin(v.x, v.y, v.z)

    /** Return `true` if `(x, y, z)` falls inside these bounds. */
    public fun isWithin(x: Double, y: Double, z: Double): Boolean =
        minX != null &&
            x >= minX!! &&
            maxX != null &&
            x <= maxX!! &&
            minY != null &&
            y >= minY!! &&
            maxY != null &&
            y <= maxY!! &&
            minZ != null &&
            z >= minZ!! &&
            maxZ != null &&
            z <= maxZ!!

    override fun toString(): String =
        "XYZBounds: [xmin=$minX xmax=$maxX ymin=$minY ymax=$maxY zmin=$minZ zmax=$maxZ]"

    private companion object {
        private const val FUDGE_FACTOR: Double = Vector.MINIMUM_RESOLUTION * 1e3

        private fun isCornerInside(one: XYZBounds, other: XYZBounds): Boolean {
            val oneMinX = one.minX ?: return false
            val oneMaxX = one.maxX ?: return false
            val oneMinY = one.minY ?: return false
            val oneMaxY = one.maxY ?: return false
            val oneMinZ = one.minZ ?: return false
            val oneMaxZ = one.maxZ ?: return false
            if (other.minX == null ||
                other.maxX == null ||
                other.minY == null ||
                other.maxY == null ||
                other.minZ == null ||
                other.maxZ == null
            ) {
                return false
            }
            return isPointInside(other, oneMinX, oneMinY, oneMinZ) ||
                isPointInside(other, oneMaxX, oneMinY, oneMinZ) ||
                isPointInside(other, oneMinX, oneMaxY, oneMinZ) ||
                isPointInside(other, oneMaxX, oneMaxY, oneMinZ) ||
                isPointInside(other, oneMinX, oneMinY, oneMaxZ) ||
                isPointInside(other, oneMaxX, oneMinY, oneMaxZ) ||
                isPointInside(other, oneMinX, oneMaxY, oneMaxZ) ||
                isPointInside(other, oneMaxX, oneMaxY, oneMaxZ)
        }

        private fun isPointInside(other: XYZBounds, x: Double, y: Double, z: Double): Boolean =
            other.minX!! <= x &&
                other.maxX!! >= x &&
                other.minY!! <= y &&
                other.maxY!! >= y &&
                other.minZ!! <= z &&
                other.maxZ!! >= z
    }
}

/**
 * Accumulator for latitude/longitude bounds in radians.
 */
public class LatLonBounds : Bounds {
    private var noLongitudeBound: Boolean = false
    private var noTopLatitudeBound: Boolean = false
    private var noBottomLatitudeBound: Boolean = false
    private var minLatitude: Double? = null
    private var maxLatitude: Double? = null
    private var leftLongitude: Double? = null
    private var rightLongitude: Double? = null

    /** Maximum latitude in radians, or `null` if unbounded or unset. */
    public fun getMaxLatitude(): Double? = maxLatitude

    /** Minimum latitude in radians, or `null` if unbounded or unset. */
    public fun getMinLatitude(): Double? = minLatitude

    /** Left longitude in radians, or `null` if unbounded or unset. */
    public fun getLeftLongitude(): Double? = leftLongitude

    /** Right longitude in radians, or `null` if unbounded or unset. */
    public fun getRightLongitude(): Double? = rightLongitude

    /** Return `true` if no longitude bound applies. */
    public fun checkNoLongitudeBound(): Boolean = noLongitudeBound

    /** Return `true` if no upper latitude bound applies. */
    public fun checkNoTopLatitudeBound(): Boolean = noTopLatitudeBound

    /** Return `true` if no lower latitude bound applies. */
    public fun checkNoBottomLatitudeBound(): Boolean = noBottomLatitudeBound

    override fun addPlane(
        planetModel: PlanetModel,
        plane: Plane,
        vararg bounds: Membership,
    ): Bounds {
        plane.recordBounds(planetModel, this, *bounds)
        return this
    }

    override fun addHorizontalPlane(
        planetModel: PlanetModel,
        latitude: Double,
        horizontalPlane: Plane,
        vararg bounds: Membership,
    ): Bounds {
        if (!noTopLatitudeBound || !noBottomLatitudeBound) {
            addLatitudeBound(latitude)
        }
        return this
    }

    override fun addVerticalPlane(
        planetModel: PlanetModel,
        longitude: Double,
        verticalPlane: Plane,
        vararg bounds: Membership,
    ): Bounds {
        if (!noLongitudeBound) {
            addLongitudeBound(longitude)
        }
        return this
    }

    override fun isWide(): Bounds = noLongitudeBound()

    override fun addXValue(point: GeoPoint): Bounds {
        if (!noLongitudeBound) {
            addLongitudeBound(point.getLongitude())
        }
        return this
    }

    override fun addYValue(point: GeoPoint): Bounds {
        if (!noLongitudeBound) {
            addLongitudeBound(point.getLongitude())
        }
        return this
    }

    override fun addZValue(point: GeoPoint): Bounds {
        if (!noTopLatitudeBound || !noBottomLatitudeBound) {
            addLatitudeBound(point.getLatitude())
        }
        return this
    }

    override fun addIntersection(
        planetModel: PlanetModel,
        plane1: Plane,
        plane2: Plane,
        vararg bounds: Membership,
    ): Bounds {
        plane1.recordBounds(planetModel, this, plane2, *bounds)
        return this
    }

    override fun addPoint(point: GeoPoint): Bounds {
        if (!noLongitudeBound) {
            addLongitudeBound(point.getLongitude())
        }
        if (!noTopLatitudeBound || !noBottomLatitudeBound) {
            addLatitudeBound(point.getLatitude())
        }
        return this
    }

    override fun noLongitudeBound(): Bounds {
        noLongitudeBound = true
        leftLongitude = null
        rightLongitude = null
        return this
    }

    override fun noTopLatitudeBound(): Bounds {
        noTopLatitudeBound = true
        maxLatitude = null
        return this
    }

    override fun noBottomLatitudeBound(): Bounds {
        noBottomLatitudeBound = true
        minLatitude = null
        return this
    }

    override fun noBound(planetModel: PlanetModel): Bounds =
        noLongitudeBound().noTopLatitudeBound().noBottomLatitudeBound()

    private fun addLatitudeBound(latitude: Double) {
        if (!noTopLatitudeBound && (maxLatitude == null || latitude > maxLatitude!!)) {
            maxLatitude = latitude
        }
        if (!noBottomLatitudeBound && (minLatitude == null || latitude < minLatitude!!)) {
            minLatitude = latitude
        }
    }

    private fun addLongitudeBound(lonInput: Double) {
        var longitude = lonInput
        if (leftLongitude == null && rightLongitude == null) {
            leftLongitude = longitude
            rightLongitude = longitude
        } else {
            var currentLeftLongitude = leftLongitude!!
            var currentRightLongitude = rightLongitude!!
            if (currentRightLongitude < currentLeftLongitude) {
                currentRightLongitude += 2.0 * PI
            }
            if (longitude < currentLeftLongitude) {
                longitude += 2.0 * PI
            }

            if (longitude < currentLeftLongitude || longitude > currentRightLongitude) {
                val leftExtensionAmt = if (longitude < currentLeftLongitude) {
                    currentLeftLongitude - longitude
                } else {
                    currentLeftLongitude + 2.0 * PI - longitude
                }
                val rightExtensionAmt = if (longitude > currentRightLongitude) {
                    longitude - currentRightLongitude
                } else {
                    longitude + 2.0 * PI - currentRightLongitude
                }
                if (leftExtensionAmt < rightExtensionAmt) {
                    currentLeftLongitude = leftLongitude!! - leftExtensionAmt
                    while (currentLeftLongitude <= -PI) {
                        currentLeftLongitude += 2.0 * PI
                    }
                    leftLongitude = currentLeftLongitude
                } else {
                    currentRightLongitude = rightLongitude!! + rightExtensionAmt
                    while (currentRightLongitude > PI) {
                        currentRightLongitude -= 2.0 * PI
                    }
                    rightLongitude = currentRightLongitude
                }
            }
        }
        var testRightLongitude = rightLongitude!!
        if (testRightLongitude < leftLongitude!!) {
            testRightLongitude += PI * 2.0
        }
        if (testRightLongitude - leftLongitude!! >= PI) {
            noLongitudeBound = true
            leftLongitude = null
            rightLongitude = null
        }
    }

    override fun toString(): String =
        "LatLonBounds [minLat=${if (noBottomLatitudeBound) "no bound" else minLatitude}, " +
            "maxLat=${if (noTopLatitudeBound) "no bound" else maxLatitude}, " +
            "leftLon=${if (noLongitudeBound) "no bound" else leftLongitude}, " +
            "rightLon=${if (noLongitudeBound) "no bound" else rightLongitude}]"
}
