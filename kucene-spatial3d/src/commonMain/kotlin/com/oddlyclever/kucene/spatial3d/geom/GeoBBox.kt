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
import kotlin.jvm.JvmField
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Interface describing a latitude/longitude geographic bounding box shape.
 */
public interface GeoBBox : GeoAreaShape, GeoSizeable {
    /**
     * Expand this bounding box in all angular directions by [angle] radians.
     */
    public fun expand(angle: Double): GeoBBox
}

/**
 * Shared base class for [GeoBBox] implementations.
 */
public abstract class GeoBaseBBox(planetModel: PlanetModel) :
    GeoBaseAreaShape(planetModel), GeoBBox {
    protected companion object {
        internal const val MIN_WIDE_EXTENT: Double = PI - Vector.MINIMUM_ANGULAR_RESOLUTION

        internal fun expandLonRange(
            leftLon: Double,
            rightLon: Double,
            angle: Double,
        ): Pair<Double, Double> {
            var currentLonSpan = rightLon - leftLon
            if (currentLonSpan < 0.0) {
                currentLonSpan += PI * 2.0
            }
            return if (currentLonSpan + 2.0 * angle >= PI * 2.0) {
                -PI to PI
            } else {
                (leftLon - angle) to (rightLon + angle)
            }
        }

        internal fun validateLatLonBounds(
            leftLon: Double,
            rightLon: Double,
            maxExtent: Double,
            minExtent: Double?,
        ): Double {
            if (leftLon < -PI || leftLon > PI) {
                throw IllegalArgumentException("Left longitude out of range")
            }
            if (rightLon < -PI || rightLon > PI) {
                throw IllegalArgumentException("Right longitude out of range")
            }
            var extent = rightLon - leftLon
            if (extent < 0.0) {
                extent += 2.0 * PI
            }
            if (maxExtent > 0.0 && extent > maxExtent) {
                throw IllegalArgumentException("Width of rectangle too great")
            }
            if (minExtent != null && extent < minExtent) {
                throw IllegalArgumentException("Width of rectangle too small")
            }
            return extent
        }

        internal fun computeMiddleLon(leftLon: Double, rightLonInput: Double): Double {
            var rightLon = rightLonInput
            while (leftLon > rightLon) {
                rightLon += PI * 2.0
            }
            return (leftLon + rightLon) * 0.5
        }
    }
}

/**
 * Factory for creating [GeoArea] shapes from either lat/lon or Cartesian XYZ bounds.
 */
public object GeoAreaFactory {
    /** Create a [GeoArea] from latitude/longitude bounds in radians. */
    public fun makeGeoArea(
        planetModel: PlanetModel,
        topLat: Double,
        bottomLat: Double,
        leftLon: Double,
        rightLon: Double,
    ): GeoArea = GeoBBoxFactory.makeGeoBBox(planetModel, topLat, bottomLat, leftLon, rightLon)

    /** Create a [GeoArea] from Cartesian `(minX..maxX, minY..maxY, minZ..maxZ)` bounds. */
    public fun makeGeoArea(
        planetModel: PlanetModel,
        minX: Double,
        maxX: Double,
        minY: Double,
        maxY: Double,
        minZ: Double,
        maxZ: Double,
    ): GeoArea = XYZSolidFactory.makeXYZSolid(planetModel, minX, maxX, minY, maxY, minZ, maxZ)
}

/**
 * Factory for constructing the canonical [GeoBBox] specialization for a lat/lon bounding box.
 */
public object GeoBBoxFactory {
    /**
     * Create a [GeoBBox] covering `[bottomLat, topLat]` and `[leftLon, rightLon]` in radians on
     * [planetModel].
     */
    public fun makeGeoBBox(
        planetModel: PlanetModel,
        topLatInput: Double,
        bottomLatInput: Double,
        leftLonInput: Double,
        rightLonInput: Double,
    ): GeoBBox {
        val topLat = if (topLatInput > PI * 0.5) PI * 0.5 else topLatInput
        val bottomLat = if (bottomLatInput < -PI * 0.5) -PI * 0.5 else bottomLatInput
        val leftLon = if (leftLonInput < -PI) -PI else leftLonInput
        val rightLon = if (rightLonInput > PI) PI else rightLonInput

        if ((longitudesEquals(leftLon, -PI) && longitudesEquals(rightLon, PI)) ||
            (longitudesEquals(rightLon, -PI) && longitudesEquals(leftLon, PI))
        ) {
            if (isNorthPole(topLat) && isSouthPole(bottomLat)) {
                return GeoWorld(planetModel)
            }
            if (latitudesEquals(topLat, bottomLat)) {
                if (isNorthPole(topLat)) {
                    return GeoDegeneratePoint(planetModel, topLat, 0.0)
                } else if (isSouthPole(bottomLat)) {
                    return GeoDegeneratePoint(planetModel, bottomLat, 0.0)
                }
                return GeoDegenerateLatitudeZone(planetModel, topLat)
            }
            if (isNorthPole(topLat)) {
                return GeoNorthLatitudeZone(planetModel, bottomLat)
            } else if (isSouthPole(bottomLat)) {
                return GeoSouthLatitudeZone(planetModel, topLat)
            }
            return GeoLatitudeZone(planetModel, topLat, bottomLat)
        }

        var extent = rightLon - leftLon
        if (extent < 0.0) {
            extent += PI * 2.0
        }
        if (isNorthPole(topLat) && isSouthPole(bottomLat)) {
            if (longitudesEquals(leftLon, rightLon)) {
                return GeoDegenerateLongitudeSlice(planetModel, leftLon)
            }
            if (extent >= PI) {
                return GeoWideLongitudeSlice(planetModel, leftLon, rightLon)
            }
            return GeoLongitudeSlice(planetModel, leftLon, rightLon)
        }
        if (longitudesEquals(leftLon, rightLon)) {
            if (latitudesEquals(topLat, bottomLat)) {
                return GeoDegeneratePoint(planetModel, topLat, leftLon)
            }
            return GeoDegenerateVerticalLine(planetModel, topLat, bottomLat, leftLon)
        }
        if (extent >= GeoWideRectangle.MIN_WIDE_EXTENT) {
            if (latitudesEquals(topLat, bottomLat)) {
                if (isNorthPole(topLat)) {
                    return GeoDegeneratePoint(planetModel, topLat, 0.0)
                } else if (isSouthPole(bottomLat)) {
                    return GeoDegeneratePoint(planetModel, bottomLat, 0.0)
                }
                return GeoWideDegenerateHorizontalLine(planetModel, topLat, leftLon, rightLon)
            }
            if (isNorthPole(topLat)) {
                return GeoWideNorthRectangle(planetModel, bottomLat, leftLon, rightLon)
            } else if (isSouthPole(bottomLat)) {
                return GeoWideSouthRectangle(planetModel, topLat, leftLon, rightLon)
            }
            return GeoWideRectangle(planetModel, topLat, bottomLat, leftLon, rightLon)
        }
        if (latitudesEquals(topLat, bottomLat)) {
            if (isNorthPole(topLat)) {
                return GeoDegeneratePoint(planetModel, topLat, 0.0)
            } else if (isSouthPole(bottomLat)) {
                return GeoDegeneratePoint(planetModel, bottomLat, 0.0)
            }
            return GeoDegenerateHorizontalLine(planetModel, topLat, leftLon, rightLon)
        }
        if (isNorthPole(topLat)) {
            return GeoNorthRectangle(planetModel, bottomLat, leftLon, rightLon)
        } else if (isSouthPole(bottomLat)) {
            return GeoSouthRectangle(planetModel, topLat, leftLon, rightLon)
        }
        return GeoRectangle(planetModel, topLat, bottomLat, leftLon, rightLon)
    }

    /** Create a [GeoBBox] from an accumulated [LatLonBounds] on [planetModel]. */
    public fun makeGeoBBox(planetModel: PlanetModel, bounds: LatLonBounds): GeoBBox {
        val topLat = if (bounds.checkNoTopLatitudeBound()) {
            PI * 0.5
        } else {
            bounds.getMaxLatitude() ?: throw IllegalArgumentException("Missing top latitude bound")
        }
        val bottomLat = if (bounds.checkNoBottomLatitudeBound()) {
            -PI * 0.5
        } else {
            bounds.getMinLatitude() ?: throw IllegalArgumentException("Missing bottom latitude bound")
        }
        val leftLon = if (bounds.checkNoLongitudeBound()) {
            -PI
        } else {
            bounds.getLeftLongitude() ?: throw IllegalArgumentException("Missing left longitude bound")
        }
        val rightLon = if (bounds.checkNoLongitudeBound()) {
            PI
        } else {
            bounds.getRightLongitude() ?: throw IllegalArgumentException("Missing right longitude bound")
        }
        return makeGeoBBox(planetModel, topLat, bottomLat, leftLon, rightLon)
    }

    private fun isNorthPole(lat: Double): Boolean = latitudesEquals(lat, PI * 0.5)

    private fun isSouthPole(lat: Double): Boolean = latitudesEquals(lat, -PI * 0.5)

    private fun latitudesEquals(lat1: Double, lat2: Double): Boolean =
        abs(lat1 - lat2) < Vector.MINIMUM_ANGULAR_RESOLUTION ||
            abs(sin(lat1) - sin(lat2)) < Vector.MINIMUM_RESOLUTION

    private fun longitudesEquals(lon1: Double, lon2: Double): Boolean =
        abs(lon1 - lon2) < Vector.MINIMUM_ANGULAR_RESOLUTION
}

/**
 * Combined membership bound for boxes wider than pi radians.
 *
 * Deduplicates Apache Lucene's four package-private `GeoWide*` inner `EitherBound` classes
 * (`GeoWideDegenerateHorizontalLine$EitherBound`, `GeoWideNorthRectangle$EitherBound`,
 * `GeoWideRectangle$EitherBound`, and `GeoWideSouthRectangle$EitherBound`).
 */
internal class EitherPlaneBound(
    private val leftPlane: SidedPlane,
    private val rightPlane: SidedPlane,
) : Membership {
    override fun isWithin(point: Vector): Boolean =
        leftPlane.isWithin(point) || rightPlane.isWithin(point)

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        leftPlane.isWithin(x, y, z) || rightPlane.isWithin(x, y, z)
}

/** Bounding box covering the entire planet surface. */
internal class GeoWorld(planetModel: PlanetModel) : GeoBaseBBox(planetModel) {
    private val originPoint: GeoPoint = GeoPoint(planetModel, 0.0, 0.0)

    override fun expand(angle: Double): GeoBBox = this

    override fun getRadius(): Double = PI

    override fun getCenter(): GeoPoint = originPoint

    override fun isWithin(x: Double, y: Double, z: Double): Boolean = true

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean = false

    override fun intersects(geoShape: GeoShape): Boolean = false

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
    }

    override fun getRelationship(shape: GeoShape): Int =
        if (shape.getEdgePoints().isNotEmpty()) GeoArea.WITHIN else GeoArea.OVERLAPS

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double = 0.0

    override fun equals(other: Any?): Boolean = other is GeoWorld && super.equals(other)

    override fun hashCode(): Int = super.hashCode()

    override fun write(output: DataOutput) {
        // Nothing needed.
    }

    override fun toString(): String = "GeoWorld: {planetmodel=$planetModel}"

    private companion object {
        private val edgePoints: Array<GeoPoint> = emptyArray()
    }
}

/** Degenerate point bounding box & zero-radius circle implementing [GeoPointShape]. */
internal class GeoDegeneratePoint : GeoPoint, GeoPointShape {
    @JvmField internal val model: PlanetModel
    private val edgePoints: Array<GeoPoint> = arrayOf(this)

    constructor(model: PlanetModel, lat: Double, lon: Double) : super(model, lat, lon) {
        this.model = model
    }

    constructor(
        model: PlanetModel,
        lat: Double,
        lon: Double,
        x: Double,
        y: Double,
        z: Double,
    ) : super(lat, lon, x, y, z) {
        this.model = model
    }

    override fun getPlanetModel(): PlanetModel = model

    override fun expand(angle: Double): GeoBBox = GeoBBoxFactory.makeGeoBBox(
        model,
        getLatitude() + angle,
        getLatitude() - angle,
        getLongitude() - angle,
        getLongitude() + angle,
    )

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean {
        if (!plane.evaluateIsZero(this)) {
            return false
        }
        for (m in bounds) {
            if (!m.isWithin(this)) {
                return false
            }
        }
        return true
    }

    override fun intersects(geoShape: GeoShape): Boolean = geoShape.isWithin(this)

    override fun getBounds(bounds: Bounds) {
        bounds.addPoint(this)
    }

    override fun computeOutsideDistance(distanceStyle: DistanceStyle, point: GeoPoint): Double =
        distanceStyle.computeDistance(this, point)

    override fun computeOutsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double = distanceStyle.computeDistance(this, x, y, z)

    override fun equals(other: Any?): Boolean {
        if (other !is GeoDegeneratePoint) return false
        return super.equals(other) &&
            other.getLatitude() == getLatitude() &&
            other.getLongitude() == getLongitude()
    }

    override fun hashCode(): Int = super.hashCode()

    override fun toString(): String =
        "GeoDegeneratePoint: {planetmodel=$model, lat=${getLatitude()}(${getLatitude() * 180.0 / PI}), " +
            "lon=${getLongitude()}(${getLongitude() * 180.0 / PI})}"

    override fun isWithin(point: Vector): Boolean = isWithin(point.x, point.y, point.z)

    override fun isWithin(x: Double, y: Double, z: Double): Boolean = isIdentical(x, y, z)

    override fun getRadius(): Double = 0.0

    override fun getCenter(): GeoPoint = this

    override fun getRelationship(shape: GeoShape): Int =
        if (shape.isWithin(this)) GeoArea.CONTAINS else GeoArea.DISJOINT

    override fun computeDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double = if (isWithin(x, y, z)) 0.0 else Double.POSITIVE_INFINITY

    override fun getDistanceBounds(
        bounds: Bounds,
        distanceStyle: DistanceStyle,
        distanceValue: Double,
    ) {
        getBounds(bounds)
    }
}

/** Narrow rectangular bounding box (`extent <= PI`). */
internal class GeoRectangle(
    planetModel: PlanetModel,
    private val topLat: Double,
    private val bottomLat: Double,
    private val leftLon: Double,
    private val rightLon: Double,
) : GeoBaseBBox(planetModel) {
    private val cosMiddleLat: Double
    private val ulhc: GeoPoint
    private val urhc: GeoPoint
    private val lrhc: GeoPoint
    private val llhc: GeoPoint
    private val topPlane: SidedPlane
    private val bottomPlane: SidedPlane
    private val leftPlane: SidedPlane
    private val rightPlane: SidedPlane
    private val backingPlane: SidedPlane
    private val topPlanePoints: Array<GeoPoint>
    private val bottomPlanePoints: Array<GeoPoint>
    private val leftPlanePoints: Array<GeoPoint>
    private val rightPlanePoints: Array<GeoPoint>
    private val centerPoint: GeoPoint
    private val edgePoints: Array<GeoPoint>

    init {
        if (topLat > PI * 0.5 || topLat < -PI * 0.5) {
            throw IllegalArgumentException("Top latitude out of range")
        }
        if (bottomLat > PI * 0.5 || bottomLat < -PI * 0.5) {
            throw IllegalArgumentException("Bottom latitude out of range")
        }
        if (topLat < bottomLat) {
            throw IllegalArgumentException("Top latitude less than bottom latitude")
        }
        validateLatLonBounds(leftLon, rightLon, PI, null)

        val sinTopLat = sin(topLat)
        val cosTopLat = cos(topLat)
        val sinBottomLat = sin(bottomLat)
        val cosBottomLat = cos(bottomLat)
        val sinLeftLon = sin(leftLon)
        val cosLeftLon = cos(leftLon)
        val sinRightLon = sin(rightLon)
        val cosRightLon = cos(rightLon)

        ulhc = GeoPoint(planetModel, sinTopLat, sinLeftLon, cosTopLat, cosLeftLon, topLat, leftLon)
        urhc = GeoPoint(planetModel, sinTopLat, sinRightLon, cosTopLat, cosRightLon, topLat, rightLon)
        lrhc = GeoPoint(planetModel, sinBottomLat, sinRightLon, cosBottomLat, cosRightLon, bottomLat, rightLon)
        llhc = GeoPoint(planetModel, sinBottomLat, sinLeftLon, cosBottomLat, cosLeftLon, bottomLat, leftLon)

        val middleLat = (topLat + bottomLat) * 0.5
        val sinMiddleLat = sin(middleLat)
        cosMiddleLat = cos(middleLat)
        val middleLon = computeMiddleLon(leftLon, rightLon)
        val sinMiddleLon = sin(middleLon)
        val cosMiddleLon = cos(middleLon)

        centerPoint = GeoPoint(planetModel, sinMiddleLat, sinMiddleLon, cosMiddleLat, cosMiddleLon)
        topPlane = SidedPlane(llhc, planetModel, sinTopLat)
        bottomPlane = SidedPlane(urhc, planetModel, sinBottomLat)
        leftPlane = SidedPlane(urhc, cosLeftLon, sinLeftLon)
        rightPlane = SidedPlane(llhc, cosRightLon, sinRightLon)
        backingPlane = SidedPlane(centerPoint, cosMiddleLon, sinMiddleLon, 0.0, 0.0)

        topPlanePoints = arrayOf(ulhc, urhc)
        bottomPlanePoints = arrayOf(llhc, lrhc)
        leftPlanePoints = arrayOf(ulhc, llhc)
        rightPlanePoints = arrayOf(urhc, lrhc)
        edgePoints = arrayOf(ulhc)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = expandLonRange(leftLon, rightLon, angle)
        return GeoBBoxFactory.makeGeoBBox(
            planetModel, topLat + angle, bottomLat - angle, newLeftLon, newRightLon,
        )
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        backingPlane.isWithin(x, y, z) &&
            topPlane.isWithin(x, y, z) &&
            bottomPlane.isWithin(x, y, z) &&
            leftPlane.isWithin(x, y, z) &&
            rightPlane.isWithin(x, y, z)

    override fun getRadius(): Double {
        val centerAngle = (rightLon - (rightLon + leftLon) * 0.5) * cosMiddleLat
        val topAngle = centerPoint.arcDistance(urhc)
        val bottomAngle = centerPoint.arcDistance(llhc)
        return max(centerAngle, max(topAngle, bottomAngle))
    }

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun getCenter(): GeoPoint = centerPoint

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean =
        plane.intersects(planetModel, topPlane, notablePoints, topPlanePoints, bounds, bottomPlane, leftPlane, rightPlane) ||
            plane.intersects(planetModel, bottomPlane, notablePoints, bottomPlanePoints, bounds, topPlane, leftPlane, rightPlane) ||
            plane.intersects(planetModel, leftPlane, notablePoints, leftPlanePoints, bounds, rightPlane, topPlane, bottomPlane) ||
            plane.intersects(planetModel, rightPlane, notablePoints, rightPlanePoints, bounds, leftPlane, topPlane, bottomPlane)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(topPlane, topPlanePoints, bottomPlane, leftPlane, rightPlane) ||
            geoShape.intersects(bottomPlane, bottomPlanePoints, topPlane, leftPlane, rightPlane) ||
            geoShape.intersects(leftPlane, leftPlanePoints, rightPlane, topPlane, bottomPlane) ||
            geoShape.intersects(rightPlane, rightPlanePoints, leftPlane, topPlane, bottomPlane)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .addHorizontalPlane(planetModel, topLat, topPlane, bottomPlane, leftPlane, rightPlane)
            .addVerticalPlane(planetModel, rightLon, rightPlane, topPlane, bottomPlane, leftPlane)
            .addHorizontalPlane(planetModel, bottomLat, bottomPlane, topPlane, leftPlane, rightPlane)
            .addVerticalPlane(planetModel, leftLon, leftPlane, topPlane, bottomPlane, rightPlane)
            .addPoint(ulhc)
            .addPoint(urhc)
            .addPoint(llhc)
            .addPoint(lrhc)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val topDistance = distanceStyle.computeDistance(planetModel, topPlane, x, y, z, bottomPlane, leftPlane, rightPlane)
        val bottomDistance = distanceStyle.computeDistance(planetModel, bottomPlane, x, y, z, topPlane, leftPlane, rightPlane)
        val leftDistance = distanceStyle.computeDistance(planetModel, leftPlane, x, y, z, rightPlane, topPlane, bottomPlane)
        val rightDistance = distanceStyle.computeDistance(planetModel, rightPlane, x, y, z, leftPlane, topPlane, bottomPlane)
        val ulhcDist = distanceStyle.computeDistance(ulhc, x, y, z)
        val urhcDist = distanceStyle.computeDistance(urhc, x, y, z)
        val lrhcDist = distanceStyle.computeDistance(lrhc, x, y, z)
        val llhcDist = distanceStyle.computeDistance(llhc, x, y, z)
        return min(
            min(min(topDistance, bottomDistance), min(leftDistance, rightDistance)),
            min(min(ulhcDist, urhcDist), min(lrhcDist, llhcDist)),
        )
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoRectangle) return false
        return super.equals(other) && other.ulhc == ulhc && other.lrhc == lrhc
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + ulhc.hashCode()
        result = 31 * result + lrhc.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, topLat)
        SerializableObject.writeDouble(output, bottomLat)
        SerializableObject.writeDouble(output, leftLon)
        SerializableObject.writeDouble(output, rightLon)
    }

    override fun toString(): String =
        "GeoRectangle: {planetmodel=$planetModel, toplat=$topLat(${topLat * 180.0 / PI}), " +
            "bottomlat=$bottomLat(${bottomLat * 180.0 / PI}), leftlon=$leftLon(${leftLon * 180.0 / PI}), " +
            "rightlon=$rightLon(${rightLon * 180.0 / PI})}"
}

/** Wide rectangular bounding box (`extent >= MIN_WIDE_EXTENT`). */
internal class GeoWideRectangle(
    planetModel: PlanetModel,
    private val topLat: Double,
    private val bottomLat: Double,
    private val leftLon: Double,
    private val rightLon: Double,
) : GeoBaseBBox(planetModel) {
    private val cosMiddleLat: Double
    private val ulhc: GeoPoint
    private val urhc: GeoPoint
    private val lrhc: GeoPoint
    private val llhc: GeoPoint
    private val topPlane: SidedPlane
    private val bottomPlane: SidedPlane
    private val leftPlane: SidedPlane
    private val rightPlane: SidedPlane
    private val topPlanePoints: Array<GeoPoint>
    private val bottomPlanePoints: Array<GeoPoint>
    private val leftPlanePoints: Array<GeoPoint>
    private val rightPlanePoints: Array<GeoPoint>
    private val centerPoint: GeoPoint
    private val eitherBound: EitherPlaneBound
    private val edgePoints: Array<GeoPoint>

    init {
        if (topLat > PI * 0.5 || topLat < -PI * 0.5) {
            throw IllegalArgumentException("Top latitude out of range")
        }
        if (bottomLat > PI * 0.5 || bottomLat < -PI * 0.5) {
            throw IllegalArgumentException("Bottom latitude out of range")
        }
        if (topLat < bottomLat) {
            throw IllegalArgumentException("Top latitude less than bottom latitude")
        }
        validateLatLonBounds(leftLon, rightLon, -1.0, MIN_WIDE_EXTENT)

        val sinTopLat = sin(topLat)
        val cosTopLat = cos(topLat)
        val sinBottomLat = sin(bottomLat)
        val cosBottomLat = cos(bottomLat)
        val sinLeftLon = sin(leftLon)
        val cosLeftLon = cos(leftLon)
        val sinRightLon = sin(rightLon)
        val cosRightLon = cos(rightLon)

        ulhc = GeoPoint(planetModel, sinTopLat, sinLeftLon, cosTopLat, cosLeftLon, topLat, leftLon)
        urhc = GeoPoint(planetModel, sinTopLat, sinRightLon, cosTopLat, cosRightLon, topLat, rightLon)
        lrhc = GeoPoint(planetModel, sinBottomLat, sinRightLon, cosBottomLat, cosRightLon, bottomLat, rightLon)
        llhc = GeoPoint(planetModel, sinBottomLat, sinLeftLon, cosBottomLat, cosLeftLon, bottomLat, leftLon)

        val middleLat = (topLat + bottomLat) * 0.5
        val sinMiddleLat = sin(middleLat)
        cosMiddleLat = cos(middleLat)
        val middleLon = computeMiddleLon(leftLon, rightLon)
        val sinMiddleLon = sin(middleLon)
        val cosMiddleLon = cos(middleLon)

        centerPoint = GeoPoint(planetModel, sinMiddleLat, sinMiddleLon, cosMiddleLat, cosMiddleLon)
        topPlane = SidedPlane(centerPoint, planetModel, sinTopLat)
        bottomPlane = SidedPlane(centerPoint, planetModel, sinBottomLat)
        leftPlane = SidedPlane(centerPoint, cosLeftLon, sinLeftLon)
        rightPlane = SidedPlane(centerPoint, cosRightLon, sinRightLon)

        topPlanePoints = arrayOf(ulhc, urhc)
        bottomPlanePoints = arrayOf(llhc, lrhc)
        leftPlanePoints = arrayOf(ulhc, llhc)
        rightPlanePoints = arrayOf(urhc, lrhc)
        eitherBound = EitherPlaneBound(leftPlane, rightPlane)
        edgePoints = arrayOf(ulhc)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = expandLonRange(leftLon, rightLon, angle)
        return GeoBBoxFactory.makeGeoBBox(
            planetModel, topLat + angle, bottomLat - angle, newLeftLon, newRightLon,
        )
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        topPlane.isWithin(x, y, z) &&
            bottomPlane.isWithin(x, y, z) &&
            (leftPlane.isWithin(x, y, z) || rightPlane.isWithin(x, y, z))

    override fun getRadius(): Double {
        val centerAngle = (rightLon - (rightLon + leftLon) * 0.5) * cosMiddleLat
        val topAngle = centerPoint.arcDistance(urhc)
        val bottomAngle = centerPoint.arcDistance(llhc)
        return max(centerAngle, max(topAngle, bottomAngle))
    }

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun getCenter(): GeoPoint = centerPoint

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean =
        plane.intersects(planetModel, topPlane, notablePoints, topPlanePoints, bounds, bottomPlane, eitherBound) ||
            plane.intersects(planetModel, bottomPlane, notablePoints, bottomPlanePoints, bounds, topPlane, eitherBound) ||
            plane.intersects(planetModel, leftPlane, notablePoints, leftPlanePoints, bounds, topPlane, bottomPlane) ||
            plane.intersects(planetModel, rightPlane, notablePoints, rightPlanePoints, bounds, topPlane, bottomPlane)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(topPlane, topPlanePoints, bottomPlane, eitherBound) ||
            geoShape.intersects(bottomPlane, bottomPlanePoints, topPlane, eitherBound) ||
            geoShape.intersects(leftPlane, leftPlanePoints, topPlane, bottomPlane) ||
            geoShape.intersects(rightPlane, rightPlanePoints, topPlane, bottomPlane)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .isWide()
            .addHorizontalPlane(planetModel, topLat, topPlane, bottomPlane, eitherBound)
            .addVerticalPlane(planetModel, rightLon, rightPlane, topPlane, bottomPlane)
            .addHorizontalPlane(planetModel, bottomLat, bottomPlane, topPlane, eitherBound)
            .addVerticalPlane(planetModel, leftLon, leftPlane, topPlane, bottomPlane)
            .addIntersection(planetModel, leftPlane, rightPlane, topPlane, bottomPlane)
            .addPoint(ulhc)
            .addPoint(urhc)
            .addPoint(lrhc)
            .addPoint(llhc)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val topDistance = distanceStyle.computeDistance(planetModel, topPlane, x, y, z, bottomPlane, eitherBound)
        val bottomDistance = distanceStyle.computeDistance(planetModel, bottomPlane, x, y, z, topPlane, eitherBound)
        val leftDistance = distanceStyle.computeDistance(planetModel, leftPlane, x, y, z, topPlane, bottomPlane)
        val rightDistance = distanceStyle.computeDistance(planetModel, rightPlane, x, y, z, topPlane, bottomPlane)
        val ulhcDist = distanceStyle.computeDistance(ulhc, x, y, z)
        val urhcDist = distanceStyle.computeDistance(urhc, x, y, z)
        val lrhcDist = distanceStyle.computeDistance(lrhc, x, y, z)
        val llhcDist = distanceStyle.computeDistance(llhc, x, y, z)
        return min(
            min(min(topDistance, bottomDistance), min(leftDistance, rightDistance)),
            min(min(ulhcDist, urhcDist), min(lrhcDist, llhcDist)),
        )
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoWideRectangle) return false
        return super.equals(other) && other.ulhc == ulhc && other.lrhc == lrhc
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + ulhc.hashCode()
        result = 31 * result + lrhc.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, topLat)
        SerializableObject.writeDouble(output, bottomLat)
        SerializableObject.writeDouble(output, leftLon)
        SerializableObject.writeDouble(output, rightLon)
    }

    override fun toString(): String =
        "GeoWideRectangle: {planetmodel=$planetModel, toplat=$topLat(${topLat * 180.0 / PI}), " +
            "bottomlat=$bottomLat(${bottomLat * 180.0 / PI}), leftlon=$leftLon(${leftLon * 180.0 / PI}), " +
            "rightlon=$rightLon(${rightLon * 180.0 / PI})}"

    internal companion object {
        internal const val MIN_WIDE_EXTENT: Double = GeoBaseBBox.MIN_WIDE_EXTENT
    }
}

/** North-pole-anchored rectangular cap (`topLat = PI/2`, `extent <= PI`). */
internal class GeoNorthRectangle(
    planetModel: PlanetModel,
    private val bottomLat: Double,
    private val leftLon: Double,
    private val rightLon: Double,
) : GeoBaseBBox(planetModel) {
    private val cosMiddleLat: Double
    private val lrhc: GeoPoint
    private val llhc: GeoPoint
    private val bottomPlane: SidedPlane
    private val leftPlane: SidedPlane
    private val rightPlane: SidedPlane
    private val backingPlane: SidedPlane
    private val bottomPlanePoints: Array<GeoPoint>
    private val leftPlanePoints: Array<GeoPoint>
    private val rightPlanePoints: Array<GeoPoint>
    private val centerPoint: GeoPoint
    private val edgePoints: Array<GeoPoint> = arrayOf(planetModel.NORTH_POLE)

    init {
        if (bottomLat > PI * 0.5 || bottomLat < -PI * 0.5) {
            throw IllegalArgumentException("Bottom latitude out of range")
        }
        validateLatLonBounds(leftLon, rightLon, PI, null)

        val sinBottomLat = sin(bottomLat)
        val cosBottomLat = cos(bottomLat)
        val sinLeftLon = sin(leftLon)
        val cosLeftLon = cos(leftLon)
        val sinRightLon = sin(rightLon)
        val cosRightLon = cos(rightLon)

        lrhc = GeoPoint(planetModel, sinBottomLat, sinRightLon, cosBottomLat, cosRightLon, bottomLat, rightLon)
        llhc = GeoPoint(planetModel, sinBottomLat, sinLeftLon, cosBottomLat, cosLeftLon, bottomLat, leftLon)

        val middleLat = (PI * 0.5 + bottomLat) * 0.5
        val sinMiddleLat = sin(middleLat)
        cosMiddleLat = cos(middleLat)
        val middleLon = computeMiddleLon(leftLon, rightLon)
        val sinMiddleLon = sin(middleLon)
        val cosMiddleLon = cos(middleLon)

        centerPoint = GeoPoint(planetModel, sinMiddleLat, sinMiddleLon, cosMiddleLat, cosMiddleLon)
        bottomPlane = SidedPlane(planetModel.NORTH_POLE, planetModel, sinBottomLat)
        leftPlane = SidedPlane(lrhc, cosLeftLon, sinLeftLon)
        rightPlane = SidedPlane(llhc, cosRightLon, sinRightLon)
        backingPlane = SidedPlane(centerPoint, cosMiddleLon, sinMiddleLon, 0.0, 0.0)

        bottomPlanePoints = arrayOf(llhc, lrhc)
        leftPlanePoints = arrayOf(planetModel.NORTH_POLE, llhc)
        rightPlanePoints = arrayOf(planetModel.NORTH_POLE, lrhc)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = expandLonRange(leftLon, rightLon, angle)
        return GeoBBoxFactory.makeGeoBBox(
            planetModel, PI * 0.5, bottomLat - angle, newLeftLon, newRightLon,
        )
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        backingPlane.isWithin(x, y, z) &&
            bottomPlane.isWithin(x, y, z) &&
            leftPlane.isWithin(x, y, z) &&
            rightPlane.isWithin(x, y, z)

    override fun getRadius(): Double {
        val centerAngle = (rightLon - (rightLon + leftLon) * 0.5) * cosMiddleLat
        val bottomAngle = centerPoint.arcDistance(llhc)
        return max(centerAngle, bottomAngle)
    }

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun getCenter(): GeoPoint = centerPoint

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean =
        plane.intersects(planetModel, bottomPlane, notablePoints, bottomPlanePoints, bounds, leftPlane, rightPlane) ||
            plane.intersects(planetModel, leftPlane, notablePoints, leftPlanePoints, bounds, rightPlane, bottomPlane) ||
            plane.intersects(planetModel, rightPlane, notablePoints, rightPlanePoints, bounds, leftPlane, bottomPlane)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(bottomPlane, bottomPlanePoints, leftPlane, rightPlane) ||
            geoShape.intersects(leftPlane, leftPlanePoints, rightPlane, bottomPlane) ||
            geoShape.intersects(rightPlane, rightPlanePoints, leftPlane, bottomPlane)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .addHorizontalPlane(planetModel, bottomLat, bottomPlane, leftPlane, rightPlane)
            .addVerticalPlane(planetModel, leftLon, leftPlane, bottomPlane, rightPlane)
            .addVerticalPlane(planetModel, rightLon, rightPlane, bottomPlane, leftPlane)
            .addPoint(llhc)
            .addPoint(lrhc)
            .addPoint(planetModel.NORTH_POLE)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val bottomDistance = distanceStyle.computeDistance(planetModel, bottomPlane, x, y, z, leftPlane, rightPlane)
        val leftDistance = distanceStyle.computeDistance(planetModel, leftPlane, x, y, z, rightPlane, bottomPlane)
        val rightDistance = distanceStyle.computeDistance(planetModel, rightPlane, x, y, z, leftPlane, bottomPlane)
        val lrhcDist = distanceStyle.computeDistance(lrhc, x, y, z)
        val llhcDist = distanceStyle.computeDistance(llhc, x, y, z)
        return min(bottomDistance, min(min(leftDistance, rightDistance), min(lrhcDist, llhcDist)))
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoNorthRectangle) return false
        return super.equals(other) && other.llhc == llhc && other.lrhc == lrhc
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + llhc.hashCode()
        result = 31 * result + lrhc.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, bottomLat)
        SerializableObject.writeDouble(output, leftLon)
        SerializableObject.writeDouble(output, rightLon)
    }

    override fun toString(): String =
        "GeoNorthRectangle: {planetmodel=$planetModel, bottomlat=$bottomLat(${bottomLat * 180.0 / PI}), " +
            "leftlon=$leftLon(${leftLon * 180.0 / PI}), rightlon=$rightLon(${rightLon * 180.0 / PI})}"
}

/** Wide north-pole-anchored rectangular cap (`extent >= MIN_WIDE_EXTENT`). */
internal class GeoWideNorthRectangle(
    planetModel: PlanetModel,
    private val bottomLat: Double,
    private val leftLon: Double,
    private val rightLon: Double,
) : GeoBaseBBox(planetModel) {
    private val cosMiddleLat: Double
    private val lrhc: GeoPoint
    private val llhc: GeoPoint
    private val bottomPlane: SidedPlane
    private val leftPlane: SidedPlane
    private val rightPlane: SidedPlane
    private val bottomPlanePoints: Array<GeoPoint>
    private val leftPlanePoints: Array<GeoPoint>
    private val rightPlanePoints: Array<GeoPoint>
    private val centerPoint: GeoPoint
    private val eitherBound: EitherPlaneBound
    private val edgePoints: Array<GeoPoint> = arrayOf(planetModel.NORTH_POLE)

    init {
        if (bottomLat > PI * 0.5 || bottomLat < -PI * 0.5) {
            throw IllegalArgumentException("Bottom latitude out of range")
        }
        validateLatLonBounds(leftLon, rightLon, -1.0, MIN_WIDE_EXTENT)

        val sinBottomLat = sin(bottomLat)
        val cosBottomLat = cos(bottomLat)
        val sinLeftLon = sin(leftLon)
        val cosLeftLon = cos(leftLon)
        val sinRightLon = sin(rightLon)
        val cosRightLon = cos(rightLon)

        lrhc = GeoPoint(planetModel, sinBottomLat, sinRightLon, cosBottomLat, cosRightLon, bottomLat, rightLon)
        llhc = GeoPoint(planetModel, sinBottomLat, sinLeftLon, cosBottomLat, cosLeftLon, bottomLat, leftLon)

        val middleLat = (PI * 0.5 + bottomLat) * 0.5
        val sinMiddleLat = sin(middleLat)
        cosMiddleLat = cos(middleLat)
        val middleLon = computeMiddleLon(leftLon, rightLon)
        val sinMiddleLon = sin(middleLon)
        val cosMiddleLon = cos(middleLon)

        centerPoint = GeoPoint(planetModel, sinMiddleLat, sinMiddleLon, cosMiddleLat, cosMiddleLon)
        bottomPlane = SidedPlane(centerPoint, planetModel, sinBottomLat)
        leftPlane = SidedPlane(centerPoint, cosLeftLon, sinLeftLon)
        rightPlane = SidedPlane(centerPoint, cosRightLon, sinRightLon)

        bottomPlanePoints = arrayOf(llhc, lrhc)
        leftPlanePoints = arrayOf(planetModel.NORTH_POLE, llhc)
        rightPlanePoints = arrayOf(planetModel.NORTH_POLE, lrhc)
        eitherBound = EitherPlaneBound(leftPlane, rightPlane)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = expandLonRange(leftLon, rightLon, angle)
        return GeoBBoxFactory.makeGeoBBox(
            planetModel, PI * 0.5, bottomLat - angle, newLeftLon, newRightLon,
        )
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        bottomPlane.isWithin(x, y, z) && (leftPlane.isWithin(x, y, z) || rightPlane.isWithin(x, y, z))

    override fun getRadius(): Double {
        val centerAngle = (rightLon - (rightLon + leftLon) * 0.5) * cosMiddleLat
        val bottomAngle = centerPoint.arcDistance(llhc)
        return max(centerAngle, bottomAngle)
    }

    override fun getCenter(): GeoPoint = centerPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean =
        plane.intersects(planetModel, bottomPlane, notablePoints, bottomPlanePoints, bounds, eitherBound) ||
            plane.intersects(planetModel, leftPlane, notablePoints, leftPlanePoints, bounds, bottomPlane) ||
            plane.intersects(planetModel, rightPlane, notablePoints, rightPlanePoints, bounds, bottomPlane)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(bottomPlane, bottomPlanePoints, eitherBound) ||
            geoShape.intersects(leftPlane, leftPlanePoints, bottomPlane) ||
            geoShape.intersects(rightPlane, rightPlanePoints, bottomPlane)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .isWide()
            .addHorizontalPlane(planetModel, bottomLat, bottomPlane, eitherBound)
            .addVerticalPlane(planetModel, leftLon, leftPlane, bottomPlane)
            .addVerticalPlane(planetModel, rightLon, rightPlane, bottomPlane)
            .addIntersection(planetModel, leftPlane, rightPlane, bottomPlane)
            .addPoint(llhc)
            .addPoint(lrhc)
            .addPoint(planetModel.NORTH_POLE)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val bottomDistance = distanceStyle.computeDistance(planetModel, bottomPlane, x, y, z, eitherBound)
        val leftDistance = distanceStyle.computeDistance(planetModel, leftPlane, x, y, z, bottomPlane)
        val rightDistance = distanceStyle.computeDistance(planetModel, rightPlane, x, y, z, bottomPlane)
        val lrhcDist = distanceStyle.computeDistance(lrhc, x, y, z)
        val llhcDist = distanceStyle.computeDistance(llhc, x, y, z)
        return min(
            min(bottomDistance, min(leftDistance, rightDistance)),
            min(lrhcDist, llhcDist),
        )
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoWideNorthRectangle) return false
        return super.equals(other) && other.llhc == llhc && other.lrhc == lrhc
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + llhc.hashCode()
        result = 31 * result + lrhc.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, bottomLat)
        SerializableObject.writeDouble(output, leftLon)
        SerializableObject.writeDouble(output, rightLon)
    }

    override fun toString(): String =
        "GeoWideNorthRectangle: {planetmodel=$planetModel, bottomlat=$bottomLat(${bottomLat * 180.0 / PI}), " +
            "leftlon=$leftLon(${leftLon * 180.0 / PI}), rightlon=$rightLon(${rightLon * 180.0 / PI})}"
}

/** South-pole-anchored rectangular cap (`bottomLat = -PI/2`, `extent <= PI`). */
internal class GeoSouthRectangle(
    planetModel: PlanetModel,
    private val topLat: Double,
    private val leftLon: Double,
    private val rightLon: Double,
) : GeoBaseBBox(planetModel) {
    private val cosMiddleLat: Double
    private val ulhc: GeoPoint
    private val urhc: GeoPoint
    private val topPlane: SidedPlane
    private val leftPlane: SidedPlane
    private val rightPlane: SidedPlane
    private val backingPlane: SidedPlane
    private val topPlanePoints: Array<GeoPoint>
    private val leftPlanePoints: Array<GeoPoint>
    private val rightPlanePoints: Array<GeoPoint>
    private val centerPoint: GeoPoint
    private val edgePoints: Array<GeoPoint> = arrayOf(planetModel.SOUTH_POLE)

    init {
        if (topLat > PI * 0.5 || topLat < -PI * 0.5) {
            throw IllegalArgumentException("Top latitude out of range")
        }
        validateLatLonBounds(leftLon, rightLon, PI, null)

        val sinTopLat = sin(topLat)
        val cosTopLat = cos(topLat)
        val sinLeftLon = sin(leftLon)
        val cosLeftLon = cos(leftLon)
        val sinRightLon = sin(rightLon)
        val cosRightLon = cos(rightLon)

        ulhc = GeoPoint(planetModel, sinTopLat, sinLeftLon, cosTopLat, cosLeftLon, topLat, leftLon)
        urhc = GeoPoint(planetModel, sinTopLat, sinRightLon, cosTopLat, cosRightLon, topLat, rightLon)

        val middleLat = (topLat - PI * 0.5) * 0.5
        val sinMiddleLat = sin(middleLat)
        cosMiddleLat = cos(middleLat)
        val middleLon = computeMiddleLon(leftLon, rightLon)
        val sinMiddleLon = sin(middleLon)
        val cosMiddleLon = cos(middleLon)

        centerPoint = GeoPoint(planetModel, sinMiddleLat, sinMiddleLon, cosMiddleLat, cosMiddleLon)
        topPlane = SidedPlane(planetModel.SOUTH_POLE, planetModel, sinTopLat)
        leftPlane = SidedPlane(urhc, cosLeftLon, sinLeftLon)
        rightPlane = SidedPlane(ulhc, cosRightLon, sinRightLon)
        backingPlane = SidedPlane(centerPoint, cosMiddleLon, sinMiddleLon, 0.0, 0.0)

        topPlanePoints = arrayOf(ulhc, urhc)
        leftPlanePoints = arrayOf(ulhc, planetModel.SOUTH_POLE)
        rightPlanePoints = arrayOf(urhc, planetModel.SOUTH_POLE)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = expandLonRange(leftLon, rightLon, angle)
        return GeoBBoxFactory.makeGeoBBox(
            planetModel, topLat + angle, -PI * 0.5, newLeftLon, newRightLon,
        )
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        backingPlane.isWithin(x, y, z) &&
            topPlane.isWithin(x, y, z) &&
            leftPlane.isWithin(x, y, z) &&
            rightPlane.isWithin(x, y, z)

    override fun getRadius(): Double {
        val centerAngle = (rightLon - (rightLon + leftLon) * 0.5) * cosMiddleLat
        val topAngle = centerPoint.arcDistance(urhc)
        return max(centerAngle, topAngle)
    }

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun getCenter(): GeoPoint = centerPoint

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean =
        plane.intersects(planetModel, topPlane, notablePoints, topPlanePoints, bounds, leftPlane, rightPlane) ||
            plane.intersects(planetModel, leftPlane, notablePoints, leftPlanePoints, bounds, rightPlane, topPlane) ||
            plane.intersects(planetModel, rightPlane, notablePoints, rightPlanePoints, bounds, leftPlane, topPlane)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(topPlane, topPlanePoints, leftPlane, rightPlane) ||
            geoShape.intersects(leftPlane, leftPlanePoints, rightPlane, topPlane) ||
            geoShape.intersects(rightPlane, rightPlanePoints, leftPlane, topPlane)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .addHorizontalPlane(planetModel, topLat, topPlane, leftPlane, rightPlane)
            .addVerticalPlane(planetModel, leftLon, leftPlane, topPlane, rightPlane)
            .addVerticalPlane(planetModel, rightLon, rightPlane, topPlane, leftPlane)
            .addPoint(urhc)
            .addPoint(ulhc)
            .addPoint(planetModel.SOUTH_POLE)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val topDistance = distanceStyle.computeDistance(planetModel, topPlane, x, y, z, leftPlane, rightPlane)
        val leftDistance = distanceStyle.computeDistance(planetModel, leftPlane, x, y, z, rightPlane, topPlane)
        val rightDistance = distanceStyle.computeDistance(planetModel, rightPlane, x, y, z, leftPlane, topPlane)
        val ulhcDist = distanceStyle.computeDistance(ulhc, x, y, z)
        val urhcDist = distanceStyle.computeDistance(urhc, x, y, z)
        return min(min(topDistance, min(leftDistance, rightDistance)), min(ulhcDist, urhcDist))
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoSouthRectangle) return false
        return super.equals(other) && other.ulhc == ulhc && other.urhc == urhc
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + ulhc.hashCode()
        result = 31 * result + urhc.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, topLat)
        SerializableObject.writeDouble(output, leftLon)
        SerializableObject.writeDouble(output, rightLon)
    }

    override fun toString(): String =
        "GeoSouthRectangle: {planetmodel=$planetModel, toplat=$topLat(${topLat * 180.0 / PI}), " +
            "leftlon=$leftLon(${leftLon * 180.0 / PI}), rightlon=$rightLon(${rightLon * 180.0 / PI})}"
}

/** Wide south-pole-anchored rectangular cap (`extent >= MIN_WIDE_EXTENT`). */
internal class GeoWideSouthRectangle(
    planetModel: PlanetModel,
    private val topLat: Double,
    private val leftLon: Double,
    private val rightLon: Double,
) : GeoBaseBBox(planetModel) {
    private val cosMiddleLat: Double
    private val ulhc: GeoPoint
    private val urhc: GeoPoint
    private val topPlane: SidedPlane
    private val leftPlane: SidedPlane
    private val rightPlane: SidedPlane
    private val topPlanePoints: Array<GeoPoint>
    private val leftPlanePoints: Array<GeoPoint>
    private val rightPlanePoints: Array<GeoPoint>
    private val centerPoint: GeoPoint
    private val eitherBound: EitherPlaneBound
    private val edgePoints: Array<GeoPoint> = arrayOf(planetModel.SOUTH_POLE)

    init {
        if (topLat > PI * 0.5 || topLat < -PI * 0.5) {
            throw IllegalArgumentException("Top latitude out of range")
        }
        validateLatLonBounds(leftLon, rightLon, -1.0, MIN_WIDE_EXTENT)

        val sinTopLat = sin(topLat)
        val cosTopLat = cos(topLat)
        val sinLeftLon = sin(leftLon)
        val cosLeftLon = cos(leftLon)
        val sinRightLon = sin(rightLon)
        val cosRightLon = cos(rightLon)

        ulhc = GeoPoint(planetModel, sinTopLat, sinLeftLon, cosTopLat, cosLeftLon, topLat, leftLon)
        urhc = GeoPoint(planetModel, sinTopLat, sinRightLon, cosTopLat, cosRightLon, topLat, rightLon)

        val middleLat = (topLat - PI * 0.5) * 0.5
        val sinMiddleLat = sin(middleLat)
        cosMiddleLat = cos(middleLat)
        val middleLon = computeMiddleLon(leftLon, rightLon)
        val sinMiddleLon = sin(middleLon)
        val cosMiddleLon = cos(middleLon)

        centerPoint = GeoPoint(planetModel, sinMiddleLat, sinMiddleLon, cosMiddleLat, cosMiddleLon)
        topPlane = SidedPlane(centerPoint, planetModel, sinTopLat)
        leftPlane = SidedPlane(centerPoint, cosLeftLon, sinLeftLon)
        rightPlane = SidedPlane(centerPoint, cosRightLon, sinRightLon)

        topPlanePoints = arrayOf(ulhc, urhc)
        leftPlanePoints = arrayOf(ulhc, planetModel.SOUTH_POLE)
        rightPlanePoints = arrayOf(urhc, planetModel.SOUTH_POLE)
        eitherBound = EitherPlaneBound(leftPlane, rightPlane)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = expandLonRange(leftLon, rightLon, angle)
        return GeoBBoxFactory.makeGeoBBox(
            planetModel, topLat + angle, -PI * 0.5, newLeftLon, newRightLon,
        )
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        topPlane.isWithin(x, y, z) && (leftPlane.isWithin(x, y, z) || rightPlane.isWithin(x, y, z))

    override fun getRadius(): Double {
        val centerAngle = (rightLon - (rightLon + leftLon) * 0.5) * cosMiddleLat
        val topAngle = centerPoint.arcDistance(urhc)
        return max(centerAngle, topAngle)
    }

    override fun getCenter(): GeoPoint = centerPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean =
        plane.intersects(planetModel, topPlane, notablePoints, topPlanePoints, bounds, eitherBound) ||
            plane.intersects(planetModel, leftPlane, notablePoints, leftPlanePoints, bounds, topPlane) ||
            plane.intersects(planetModel, rightPlane, notablePoints, rightPlanePoints, bounds, topPlane)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(topPlane, topPlanePoints, eitherBound) ||
            geoShape.intersects(leftPlane, leftPlanePoints, topPlane) ||
            geoShape.intersects(rightPlane, rightPlanePoints, topPlane)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .isWide()
            .addHorizontalPlane(planetModel, topLat, topPlane, eitherBound)
            .addVerticalPlane(planetModel, rightLon, rightPlane, topPlane)
            .addVerticalPlane(planetModel, leftLon, leftPlane, topPlane)
            .addIntersection(planetModel, leftPlane, rightPlane, topPlane)
            .addPoint(ulhc)
            .addPoint(urhc)
            .addPoint(planetModel.SOUTH_POLE)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val topDistance = distanceStyle.computeDistance(planetModel, topPlane, x, y, z, eitherBound)
        val leftDistance = distanceStyle.computeDistance(planetModel, leftPlane, x, y, z, topPlane)
        val rightDistance = distanceStyle.computeDistance(planetModel, rightPlane, x, y, z, topPlane)
        val ulhcDist = distanceStyle.computeDistance(ulhc, x, y, z)
        val urhcDist = distanceStyle.computeDistance(urhc, x, y, z)
        return min(min(topDistance, min(leftDistance, rightDistance)), min(ulhcDist, urhcDist))
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoWideSouthRectangle) return false
        return super.equals(other) && other.ulhc == ulhc && other.urhc == urhc
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + ulhc.hashCode()
        result = 31 * result + urhc.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, topLat)
        SerializableObject.writeDouble(output, leftLon)
        SerializableObject.writeDouble(output, rightLon)
    }

    override fun toString(): String =
        "GeoWideSouthRectangle: {planetmodel=$planetModel, toplat=$topLat(${topLat * 180.0 / PI}), " +
            "leftlon=$leftLon(${leftLon * 180.0 / PI}), rightlon=$rightLon(${rightLon * 180.0 / PI})}"
}

/** Full-longitude band `[bottomLat, topLat]`. */
internal class GeoLatitudeZone(
    planetModel: PlanetModel,
    private val topLat: Double,
    private val bottomLat: Double,
) : GeoBaseBBox(planetModel) {
    private val cosTopLat: Double = cos(topLat)
    private val cosBottomLat: Double = cos(bottomLat)
    private val topPlane: SidedPlane
    private val bottomPlane: SidedPlane
    private val interiorPoint: GeoPoint
    private val topBoundaryPoint: GeoPoint
    private val bottomBoundaryPoint: GeoPoint
    private val edgePoints: Array<GeoPoint>

    init {
        val sinTopLat = sin(topLat)
        val sinBottomLat = sin(bottomLat)
        val middleLat = (topLat + bottomLat) * 0.5
        val sinMiddleLat = sin(middleLat)
        interiorPoint = GeoPoint(planetModel, sinMiddleLat, 0.0, sqrt(1.0 - sinMiddleLat * sinMiddleLat), 1.0)
        topBoundaryPoint = GeoPoint(planetModel, sinTopLat, 0.0, sqrt(1.0 - sinTopLat * sinTopLat), 1.0)
        bottomBoundaryPoint = GeoPoint(planetModel, sinBottomLat, 0.0, sqrt(1.0 - sinBottomLat * sinBottomLat), 1.0)
        topPlane = SidedPlane(interiorPoint, planetModel, sinTopLat)
        bottomPlane = SidedPlane(interiorPoint, planetModel, sinBottomLat)
        edgePoints = arrayOf(topBoundaryPoint, bottomBoundaryPoint)
    }

    override fun expand(angle: Double): GeoBBox =
        GeoBBoxFactory.makeGeoBBox(planetModel, topLat + angle, bottomLat - angle, -PI, PI)

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        topPlane.isWithin(x, y, z) && bottomPlane.isWithin(x, y, z)

    override fun getRadius(): Double {
        if (topLat > 0.0 && bottomLat < 0.0) return PI
        return max(cosTopLat, cosBottomLat) * PI
    }

    override fun getCenter(): GeoPoint = interiorPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean =
        plane.intersects(planetModel, topPlane, notablePoints, planePoints, bounds, bottomPlane) ||
            plane.intersects(planetModel, bottomPlane, notablePoints, planePoints, bounds, topPlane)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(topPlane, planePoints, bottomPlane) ||
            geoShape.intersects(bottomPlane, planePoints, topPlane)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .noLongitudeBound()
            .addHorizontalPlane(planetModel, topLat, topPlane)
            .addHorizontalPlane(planetModel, bottomLat, bottomPlane)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val topDist = distanceStyle.computeDistance(planetModel, topPlane, x, y, z, bottomPlane)
        val bottomDist = distanceStyle.computeDistance(planetModel, bottomPlane, x, y, z, topPlane)
        return min(topDist, bottomDist)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoLatitudeZone) return false
        return super.equals(other) &&
            other.topBoundaryPoint == topBoundaryPoint &&
            other.bottomBoundaryPoint == bottomBoundaryPoint
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + topBoundaryPoint.hashCode()
        result = 31 * result + bottomBoundaryPoint.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, topLat)
        SerializableObject.writeDouble(output, bottomLat)
    }

    override fun toString(): String =
        "GeoLatitudeZone: {planetmodel=$planetModel, toplat=$topLat(${topLat * 180.0 / PI}), " +
            "bottomlat=$bottomLat(${bottomLat * 180.0 / PI})}"

    private companion object {
        private val planePoints: Array<GeoPoint> = emptyArray()
    }
}

/** North polar cap band `[bottomLat, PI/2]`. */
internal class GeoNorthLatitudeZone(
    planetModel: PlanetModel,
    private val bottomLat: Double,
) : GeoBaseBBox(planetModel) {
    private val cosBottomLat: Double = cos(bottomLat)
    private val bottomPlane: SidedPlane
    private val interiorPoint: GeoPoint
    private val bottomBoundaryPoint: GeoPoint
    private val edgePoints: Array<GeoPoint>

    init {
        val sinBottomLat = sin(bottomLat)
        val middleLat = (PI * 0.5 + bottomLat) * 0.5
        val sinMiddleLat = sin(middleLat)
        interiorPoint = GeoPoint(planetModel, sinMiddleLat, 0.0, sqrt(1.0 - sinMiddleLat * sinMiddleLat), 1.0)
        bottomBoundaryPoint = GeoPoint(planetModel, sinBottomLat, 0.0, sqrt(1.0 - sinBottomLat * sinBottomLat), 1.0)
        bottomPlane = SidedPlane(interiorPoint, planetModel, sinBottomLat)
        edgePoints = arrayOf(bottomBoundaryPoint)
    }

    override fun expand(angle: Double): GeoBBox =
        GeoBBoxFactory.makeGeoBBox(planetModel, PI * 0.5, bottomLat - angle, -PI, PI)

    override fun isWithin(x: Double, y: Double, z: Double): Boolean = bottomPlane.isWithin(x, y, z)

    override fun getRadius(): Double = if (bottomLat < 0.0) PI else cosBottomLat * PI

    override fun getCenter(): GeoPoint = interiorPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean = plane.intersects(planetModel, bottomPlane, notablePoints, planePoints, bounds)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(bottomPlane, planePoints)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds.addHorizontalPlane(planetModel, bottomLat, bottomPlane)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double = distanceStyle.computeDistance(planetModel, bottomPlane, x, y, z)

    override fun equals(other: Any?): Boolean {
        if (other !is GeoNorthLatitudeZone) return false
        return super.equals(other) && other.bottomBoundaryPoint == bottomBoundaryPoint
    }

    override fun hashCode(): Int = 31 * super.hashCode() + bottomBoundaryPoint.hashCode()

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, bottomLat)
    }

    override fun toString(): String =
        "GeoNorthLatitudeZone: {planetmodel=$planetModel, bottomlat=$bottomLat(${bottomLat * 180.0 / PI})}"

    private companion object {
        private val planePoints: Array<GeoPoint> = emptyArray()
    }
}

/** South polar cap band `[-PI/2, topLat]`. */
internal class GeoSouthLatitudeZone(
    planetModel: PlanetModel,
    private val topLat: Double,
) : GeoBaseBBox(planetModel) {
    private val cosTopLat: Double = cos(topLat)
    private val topPlane: SidedPlane
    private val interiorPoint: GeoPoint
    private val topBoundaryPoint: GeoPoint
    private val edgePoints: Array<GeoPoint>

    init {
        val sinTopLat = sin(topLat)
        val middleLat = (topLat - PI * 0.5) * 0.5
        val sinMiddleLat = sin(middleLat)
        interiorPoint = GeoPoint(planetModel, sinMiddleLat, 0.0, sqrt(1.0 - sinMiddleLat * sinMiddleLat), 1.0)
        topBoundaryPoint = GeoPoint(planetModel, sinTopLat, 0.0, sqrt(1.0 - sinTopLat * sinTopLat), 1.0)
        topPlane = SidedPlane(interiorPoint, planetModel, sinTopLat)
        edgePoints = arrayOf(topBoundaryPoint)
    }

    override fun expand(angle: Double): GeoBBox =
        GeoBBoxFactory.makeGeoBBox(planetModel, topLat + angle, -PI * 0.5, -PI, PI)

    override fun isWithin(x: Double, y: Double, z: Double): Boolean = topPlane.isWithin(x, y, z)

    override fun getRadius(): Double = if (topLat > 0.0) PI else cosTopLat * PI

    override fun getCenter(): GeoPoint = interiorPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean = plane.intersects(planetModel, topPlane, notablePoints, planePoints, bounds)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(topPlane, planePoints)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds.addHorizontalPlane(planetModel, topLat, topPlane)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double = distanceStyle.computeDistance(planetModel, topPlane, x, y, z)

    override fun equals(other: Any?): Boolean {
        if (other !is GeoSouthLatitudeZone) return false
        return super.equals(other) && other.topBoundaryPoint == topBoundaryPoint
    }

    override fun hashCode(): Int = 31 * super.hashCode() + topBoundaryPoint.hashCode()

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, topLat)
    }

    override fun toString(): String =
        "GeoSouthLatitudeZone: {planetmodel=$planetModel, toplat=$topLat(${topLat * 180.0 / PI})}"

    private companion object {
        private val planePoints: Array<GeoPoint> = emptyArray()
    }
}

/** Narrow pole-to-pole longitude slice (`extent <= PI`). */
internal class GeoLongitudeSlice(
    planetModel: PlanetModel,
    private val leftLon: Double,
    private val rightLon: Double,
) : GeoBaseBBox(planetModel) {
    private val leftPlane: SidedPlane
    private val rightPlane: SidedPlane
    private val backingPlane: SidedPlane
    private val planePoints: Array<GeoPoint> = arrayOf(planetModel.NORTH_POLE, planetModel.SOUTH_POLE)
    private val centerPoint: GeoPoint
    private val edgePoints: Array<GeoPoint> = arrayOf(planetModel.NORTH_POLE)

    init {
        validateLatLonBounds(leftLon, rightLon, PI, null)
        val sinLeftLon = sin(leftLon)
        val cosLeftLon = cos(leftLon)
        val sinRightLon = sin(rightLon)
        val cosRightLon = cos(rightLon)
        val middleLon = computeMiddleLon(leftLon, rightLon)
        val sinMiddleLon = sin(middleLon)
        val cosMiddleLon = cos(middleLon)
        centerPoint = GeoPoint(planetModel, 0.0, sinMiddleLon, 1.0, cosMiddleLon)
        leftPlane = SidedPlane(centerPoint, cosLeftLon, sinLeftLon)
        rightPlane = SidedPlane(centerPoint, cosRightLon, sinRightLon)
        backingPlane = SidedPlane(centerPoint, cosMiddleLon, sinMiddleLon, 0.0, 0.0)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = expandLonRange(leftLon, rightLon, angle)
        return GeoBBoxFactory.makeGeoBBox(planetModel, PI * 0.5, -PI * 0.5, newLeftLon, newRightLon)
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        backingPlane.isWithin(x, y, z) && leftPlane.isWithin(x, y, z) && rightPlane.isWithin(x, y, z)

    override fun getRadius(): Double {
        var extent = rightLon - leftLon
        if (extent < 0.0) extent += PI * 2.0
        return max(PI * 0.5, extent * 0.5)
    }

    override fun getCenter(): GeoPoint = centerPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean =
        plane.intersects(planetModel, leftPlane, notablePoints, planePoints, bounds, rightPlane) ||
            plane.intersects(planetModel, rightPlane, notablePoints, planePoints, bounds, leftPlane)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(leftPlane, planePoints, rightPlane) ||
            geoShape.intersects(rightPlane, planePoints, leftPlane)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .addVerticalPlane(planetModel, leftLon, leftPlane, rightPlane)
            .addVerticalPlane(planetModel, rightLon, rightPlane, leftPlane)
            .addPoint(planetModel.NORTH_POLE)
            .addPoint(planetModel.SOUTH_POLE)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val leftDist = distanceStyle.computeDistance(planetModel, leftPlane, x, y, z, rightPlane)
        val rightDist = distanceStyle.computeDistance(planetModel, rightPlane, x, y, z, leftPlane)
        val northDist = distanceStyle.computeDistance(planetModel.NORTH_POLE, x, y, z)
        val southDist = distanceStyle.computeDistance(planetModel.SOUTH_POLE, x, y, z)
        return min(min(northDist, southDist), min(leftDist, rightDist))
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoLongitudeSlice) return false
        return super.equals(other) && other.leftLon == leftLon && other.rightLon == rightLon
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        var temp = leftLon.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        temp = rightLon.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, leftLon)
        SerializableObject.writeDouble(output, rightLon)
    }

    override fun toString(): String =
        "GeoLongitudeSlice: {planetmodel=$planetModel, leftlon=$leftLon(${leftLon * 180.0 / PI}), " +
            "rightlon=$rightLon(${rightLon * 180.0 / PI})}"
}

/** Wide pole-to-pole longitude slice (`extent >= MIN_WIDE_EXTENT`). */
internal class GeoWideLongitudeSlice(
    planetModel: PlanetModel,
    private val leftLon: Double,
    private val rightLon: Double,
) : GeoBaseBBox(planetModel) {
    private val leftPlane: SidedPlane
    private val rightPlane: SidedPlane
    private val planePoints: Array<GeoPoint> = arrayOf(planetModel.NORTH_POLE, planetModel.SOUTH_POLE)
    private val centerPoint: GeoPoint
    private val edgePoints: Array<GeoPoint> = arrayOf(planetModel.NORTH_POLE)

    init {
        validateLatLonBounds(leftLon, rightLon, -1.0, MIN_WIDE_EXTENT)
        val sinLeftLon = sin(leftLon)
        val cosLeftLon = cos(leftLon)
        val sinRightLon = sin(rightLon)
        val cosRightLon = cos(rightLon)
        var middleLon = computeMiddleLon(leftLon, rightLon)
        while (middleLon > PI) middleLon -= PI * 2.0
        while (middleLon < -PI) middleLon += PI * 2.0
        centerPoint = GeoPoint(planetModel, 0.0, middleLon)
        leftPlane = SidedPlane(centerPoint, cosLeftLon, sinLeftLon)
        rightPlane = SidedPlane(centerPoint, cosRightLon, sinRightLon)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = expandLonRange(leftLon, rightLon, angle)
        return GeoBBoxFactory.makeGeoBBox(planetModel, PI * 0.5, -PI * 0.5, newLeftLon, newRightLon)
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        leftPlane.isWithin(x, y, z) || rightPlane.isWithin(x, y, z)

    override fun getRadius(): Double {
        var extent = rightLon - leftLon
        if (extent < 0.0) extent += PI * 2.0
        return max(PI * 0.5, extent * 0.5)
    }

    override fun getCenter(): GeoPoint = centerPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean =
        plane.intersects(planetModel, leftPlane, notablePoints, planePoints, bounds) ||
            plane.intersects(planetModel, rightPlane, notablePoints, planePoints, bounds)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(leftPlane, planePoints) || geoShape.intersects(rightPlane, planePoints)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .isWide()
            .addVerticalPlane(planetModel, leftLon, leftPlane)
            .addVerticalPlane(planetModel, rightLon, rightPlane)
            .addIntersection(planetModel, leftPlane, rightPlane)
            .addPoint(planetModel.NORTH_POLE)
            .addPoint(planetModel.SOUTH_POLE)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val leftDist = distanceStyle.computeDistance(planetModel, leftPlane, x, y, z)
        val rightDist = distanceStyle.computeDistance(planetModel, rightPlane, x, y, z)
        val northDist = distanceStyle.computeDistance(planetModel.NORTH_POLE, x, y, z)
        val southDist = distanceStyle.computeDistance(planetModel.SOUTH_POLE, x, y, z)
        return min(min(leftDist, rightDist), min(northDist, southDist))
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoWideLongitudeSlice) return false
        return super.equals(other) && other.leftLon == leftLon && other.rightLon == rightLon
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        var temp = leftLon.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        temp = rightLon.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, leftLon)
        SerializableObject.writeDouble(output, rightLon)
    }

    override fun toString(): String =
        "GeoWideLongitudeSlice: {planetmodel=$planetModel, leftlon=$leftLon(${leftLon * 180.0 / PI}), " +
            "rightlon=$rightLon(${rightLon * 180.0 / PI})}"
}

/** Narrow constant-latitude arc (`extent <= PI`). */
internal class GeoDegenerateHorizontalLine(
    planetModel: PlanetModel,
    private val latitude: Double,
    private val leftLon: Double,
    private val rightLon: Double,
) : GeoBaseBBox(planetModel) {
    private val lhc: GeoPoint
    private val rhc: GeoPoint
    private val plane: Plane
    private val leftPlane: SidedPlane
    private val rightPlane: SidedPlane
    private val planePoints: Array<GeoPoint>
    private val centerPoint: GeoPoint
    private val edgePoints: Array<GeoPoint>

    init {
        if (latitude > PI * 0.5 || latitude < -PI * 0.5) {
            throw IllegalArgumentException("Latitude out of range")
        }
        validateLatLonBounds(leftLon, rightLon, PI, null)

        val sinLat = sin(latitude)
        val cosLat = cos(latitude)
        val sinLeftLon = sin(leftLon)
        val cosLeftLon = cos(leftLon)
        val sinRightLon = sin(rightLon)
        val cosRightLon = cos(rightLon)

        lhc = GeoPoint(planetModel, sinLat, sinLeftLon, cosLat, cosLeftLon, latitude, leftLon)
        rhc = GeoPoint(planetModel, sinLat, sinRightLon, cosLat, cosRightLon, latitude, rightLon)
        plane = Plane(planetModel, sinLat)

        val middleLon = computeMiddleLon(leftLon, rightLon)
        centerPoint = GeoPoint(planetModel, sinLat, sin(middleLon), cosLat, cos(middleLon))
        leftPlane = SidedPlane(rhc, cosLeftLon, sinLeftLon)
        rightPlane = SidedPlane(lhc, cosRightLon, sinRightLon)
        planePoints = arrayOf(lhc, rhc)
        edgePoints = arrayOf(centerPoint)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = expandLonRange(leftLon, rightLon, angle)
        return GeoBBoxFactory.makeGeoBBox(
            planetModel, latitude + angle, latitude - angle, newLeftLon, newRightLon,
        )
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        plane.evaluateIsZero(x, y, z) && leftPlane.isWithin(x, y, z) && rightPlane.isWithin(x, y, z)

    override fun getRadius(): Double =
        max(centerPoint.arcDistance(rhc), centerPoint.arcDistance(lhc))

    override fun getCenter(): GeoPoint = centerPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean = plane.intersects(planetModel, this.plane, notablePoints, planePoints, bounds, leftPlane, rightPlane)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(plane, planePoints, leftPlane, rightPlane)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .addHorizontalPlane(planetModel, latitude, plane, leftPlane, rightPlane)
            .addPoint(lhc)
            .addPoint(rhc)
    }

    override fun getRelationship(shape: GeoShape): Int = when {
        intersects(shape) -> GeoArea.OVERLAPS
        shape.isWithin(centerPoint) -> GeoArea.CONTAINS
        else -> GeoArea.DISJOINT
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val dist = distanceStyle.computeDistance(planetModel, plane, x, y, z, leftPlane, rightPlane)
        val lhcDist = distanceStyle.computeDistance(lhc, x, y, z)
        val rhcDist = distanceStyle.computeDistance(rhc, x, y, z)
        return min(dist, min(lhcDist, rhcDist))
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoDegenerateHorizontalLine) return false
        return super.equals(other) && other.lhc == lhc && other.rhc == rhc
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + lhc.hashCode()
        result = 31 * result + rhc.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, latitude)
        SerializableObject.writeDouble(output, leftLon)
        SerializableObject.writeDouble(output, rightLon)
    }

    override fun toString(): String =
        "GeoDegenerateHorizontalLine: {planetmodel=$planetModel, latitude=$latitude(${latitude * 180.0 / PI}), " +
            "leftlon=$leftLon(${leftLon * 180.0 / PI}), rightLon=$rightLon(${rightLon * 180.0 / PI})}"
}

/** Wide constant-latitude arc (`extent >= MIN_WIDE_EXTENT`). */
internal class GeoWideDegenerateHorizontalLine(
    planetModel: PlanetModel,
    private val latitude: Double,
    private val leftLon: Double,
    private val rightLon: Double,
) : GeoBaseBBox(planetModel) {
    private val lhc: GeoPoint
    private val rhc: GeoPoint
    private val plane: Plane
    private val leftPlane: SidedPlane
    private val rightPlane: SidedPlane
    private val planePoints: Array<GeoPoint>
    private val centerPoint: GeoPoint
    private val eitherBound: EitherPlaneBound
    private val edgePoints: Array<GeoPoint>

    init {
        if (latitude > PI * 0.5 || latitude < -PI * 0.5) {
            throw IllegalArgumentException("Latitude out of range")
        }
        validateLatLonBounds(leftLon, rightLon, -1.0, MIN_WIDE_EXTENT)

        val sinLat = sin(latitude)
        val cosLat = cos(latitude)
        val sinLeftLon = sin(leftLon)
        val cosLeftLon = cos(leftLon)
        val sinRightLon = sin(rightLon)
        val cosRightLon = cos(rightLon)

        lhc = GeoPoint(planetModel, sinLat, sinLeftLon, cosLat, cosLeftLon, latitude, leftLon)
        rhc = GeoPoint(planetModel, sinLat, sinRightLon, cosLat, cosRightLon, latitude, rightLon)
        plane = Plane(planetModel, sinLat)

        val middleLon = computeMiddleLon(leftLon, rightLon)
        centerPoint = GeoPoint(planetModel, sinLat, sin(middleLon), cosLat, cos(middleLon))
        leftPlane = SidedPlane(centerPoint, cosLeftLon, sinLeftLon)
        rightPlane = SidedPlane(centerPoint, cosRightLon, sinRightLon)
        planePoints = arrayOf(lhc, rhc)
        eitherBound = EitherPlaneBound(leftPlane, rightPlane)
        edgePoints = arrayOf(centerPoint)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = expandLonRange(leftLon, rightLon, angle)
        return GeoBBoxFactory.makeGeoBBox(
            planetModel, latitude + angle, latitude - angle, newLeftLon, newRightLon,
        )
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        plane.evaluateIsZero(x, y, z) && (leftPlane.isWithin(x, y, z) || rightPlane.isWithin(x, y, z))

    override fun getRadius(): Double =
        max(centerPoint.arcDistance(rhc), centerPoint.arcDistance(lhc))

    override fun getCenter(): GeoPoint = centerPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean = plane.intersects(planetModel, this.plane, notablePoints, planePoints, bounds, eitherBound)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(plane, planePoints, eitherBound)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .isWide()
            .addHorizontalPlane(planetModel, latitude, plane, eitherBound)
            .addPoint(lhc)
            .addPoint(rhc)
    }

    override fun getRelationship(shape: GeoShape): Int = when {
        intersects(shape) -> GeoArea.OVERLAPS
        shape.isWithin(centerPoint) -> GeoArea.CONTAINS
        else -> GeoArea.DISJOINT
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val dist = distanceStyle.computeDistance(planetModel, plane, x, y, z, eitherBound)
        val lhcDist = distanceStyle.computeDistance(lhc, x, y, z)
        val rhcDist = distanceStyle.computeDistance(rhc, x, y, z)
        return min(dist, min(lhcDist, rhcDist))
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoWideDegenerateHorizontalLine) return false
        return super.equals(other) && other.lhc == lhc && other.rhc == rhc
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + lhc.hashCode()
        result = 31 * result + rhc.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, latitude)
        SerializableObject.writeDouble(output, leftLon)
        SerializableObject.writeDouble(output, rightLon)
    }

    override fun toString(): String =
        "GeoWideDegenerateHorizontalLine: {planetmodel=$planetModel, latitude=$latitude(${latitude * 180.0 / PI}), " +
            "leftlon=$leftLon(${leftLon * 180.0 / PI}), rightLon=$rightLon(${rightLon * 180.0 / PI})}"
}

/** Degenerate vertical meridian arc `[bottomLat, topLat]` at fixed [longitude]. */
public class GeoDegenerateVerticalLine(
    planetModel: PlanetModel,
    private val topLat: Double,
    private val bottomLat: Double,
    private val longitude: Double,
) : GeoBaseBBox(planetModel) {
    private val uhc: GeoPoint
    private val lhc: GeoPoint
    private val topPlane: SidedPlane
    private val bottomPlane: SidedPlane
    private val boundingPlane: SidedPlane
    private val plane: Plane
    private val planePoints: Array<GeoPoint>
    private val centerPoint: GeoPoint
    private val edgePoints: Array<GeoPoint>

    init {
        if (topLat > PI * 0.5 || topLat < -PI * 0.5) {
            throw IllegalArgumentException("Top latitude out of range")
        }
        if (bottomLat > PI * 0.5 || bottomLat < -PI * 0.5) {
            throw IllegalArgumentException("Bottom latitude out of range")
        }
        if (topLat < bottomLat) {
            throw IllegalArgumentException("Top latitude less than bottom latitude")
        }
        if (longitude < -PI || longitude > PI) {
            throw IllegalArgumentException("Longitude out of range")
        }

        val sinTopLat = sin(topLat)
        val cosTopLat = cos(topLat)
        val sinBottomLat = sin(bottomLat)
        val cosBottomLat = cos(bottomLat)
        val sinLon = sin(longitude)
        val cosLon = cos(longitude)

        uhc = GeoPoint(planetModel, sinTopLat, sinLon, cosTopLat, cosLon, topLat, longitude)
        lhc = GeoPoint(planetModel, sinBottomLat, sinLon, cosBottomLat, cosLon, bottomLat, longitude)
        plane = Plane(cosLon, sinLon)

        val middleLat = (topLat + bottomLat) * 0.5
        centerPoint = GeoPoint(planetModel, sin(middleLat), sinLon, cos(middleLat), cosLon)
        topPlane = SidedPlane(lhc, planetModel, sinTopLat)
        bottomPlane = SidedPlane(uhc, planetModel, sinBottomLat)
        boundingPlane = SidedPlane(centerPoint, -sinLon, cosLon)
        planePoints = arrayOf(uhc, lhc)
        edgePoints = arrayOf(centerPoint)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = if (4.0 * angle >= PI * 2.0) {
            -PI to PI
        } else {
            (longitude - angle) to (longitude + angle)
        }
        return GeoBBoxFactory.makeGeoBBox(
            planetModel, topLat + angle, bottomLat - angle, newLeftLon, newRightLon,
        )
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        plane.evaluateIsZero(x, y, z) &&
            boundingPlane.isWithin(x, y, z) &&
            topPlane.isWithin(x, y, z) &&
            bottomPlane.isWithin(x, y, z)

    override fun getRadius(): Double =
        max(centerPoint.arcDistance(uhc), centerPoint.arcDistance(lhc))

    override fun getCenter(): GeoPoint = centerPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean = plane.intersects(
        planetModel, this.plane, notablePoints, planePoints, bounds, boundingPlane, topPlane, bottomPlane,
    )

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(plane, planePoints, boundingPlane, topPlane, bottomPlane)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .addVerticalPlane(planetModel, longitude, plane, boundingPlane, topPlane, bottomPlane)
            .addPoint(uhc)
            .addPoint(lhc)
    }

    override fun getRelationship(shape: GeoShape): Int = when {
        intersects(shape) -> GeoArea.OVERLAPS
        shape.isWithin(centerPoint) -> GeoArea.CONTAINS
        else -> GeoArea.DISJOINT
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val dist = distanceStyle.computeDistance(planetModel, plane, x, y, z, topPlane, bottomPlane, boundingPlane)
        val uhcDist = distanceStyle.computeDistance(uhc, x, y, z)
        val lhcDist = distanceStyle.computeDistance(lhc, x, y, z)
        return min(dist, min(uhcDist, lhcDist))
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoDegenerateVerticalLine) return false
        return super.equals(other) && other.uhc == uhc && other.lhc == lhc
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + uhc.hashCode()
        result = 31 * result + lhc.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, topLat)
        SerializableObject.writeDouble(output, bottomLat)
        SerializableObject.writeDouble(output, longitude)
    }

    override fun toString(): String =
        "GeoDegenerateVerticalLine: {longitude=$longitude(${longitude * 180.0 / PI}), " +
            "toplat=$topLat(${topLat * 180.0 / PI}), bottomlat=$bottomLat(${bottomLat * 180.0 / PI})}"
}

/** Full-longitude circle at a single constant [latitude]. */
internal class GeoDegenerateLatitudeZone(
    planetModel: PlanetModel,
    private val latitude: Double,
) : GeoBaseBBox(planetModel) {
    private val sinLatitude: Double = sin(latitude)
    private val plane: Plane = Plane(planetModel, sinLatitude)
    private val interiorPoint: GeoPoint =
        GeoPoint(planetModel, sinLatitude, 0.0, cos(latitude), 1.0)
    private val edgePoints: Array<GeoPoint> = arrayOf(interiorPoint)

    override fun expand(angle: Double): GeoBBox =
        GeoBBoxFactory.makeGeoBBox(planetModel, latitude + angle, latitude - angle, -PI, PI)

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        abs(z - sinLatitude) < 1e-10

    override fun getRadius(): Double = PI

    override fun getCenter(): GeoPoint = interiorPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean = plane.intersects(planetModel, this.plane, notablePoints, planePoints, bounds)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(plane, planePoints)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds.noLongitudeBound().addHorizontalPlane(planetModel, latitude, plane)
    }

    override fun getRelationship(shape: GeoShape): Int = when {
        intersects(shape) -> GeoArea.OVERLAPS
        shape.isWithin(interiorPoint) -> GeoArea.CONTAINS
        else -> GeoArea.DISJOINT
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double = distanceStyle.computeDistance(planetModel, plane, x, y, z)

    override fun equals(other: Any?): Boolean {
        if (other !is GeoDegenerateLatitudeZone) return false
        return super.equals(other) && other.latitude == latitude
    }

    override fun hashCode(): Int {
        val temp = latitude.toBits()
        return 31 * super.hashCode() + (temp xor (temp ushr 32)).toInt()
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, latitude)
    }

    override fun toString(): String =
        "GeoDegenerateLatitudeZone: {planetmodel=$planetModel, lat=$latitude(${latitude * 180.0 / PI})}"

    private companion object {
        private val planePoints: Array<GeoPoint> = emptyArray()
    }
}

/** Pole-to-pole meridian line at a single constant [longitude]. */
internal class GeoDegenerateLongitudeSlice(
    planetModel: PlanetModel,
    private val longitude: Double,
) : GeoBaseBBox(planetModel) {
    private val plane: Plane
    private val boundingPlane: SidedPlane
    private val interiorPoint: GeoPoint
    private val edgePoints: Array<GeoPoint>
    private val planePoints: Array<GeoPoint> = arrayOf(planetModel.NORTH_POLE, planetModel.SOUTH_POLE)

    init {
        if (longitude < -PI || longitude > PI) {
            throw IllegalArgumentException("Longitude out of range")
        }
        val sinLon = sin(longitude)
        val cosLon = cos(longitude)
        plane = Plane(cosLon, sinLon)
        interiorPoint = GeoPoint(planetModel, 0.0, sinLon, 1.0, cosLon)
        boundingPlane = SidedPlane(interiorPoint, -sinLon, cosLon)
        edgePoints = arrayOf(interiorPoint)
    }

    override fun expand(angle: Double): GeoBBox {
        val (newLeftLon, newRightLon) = if (4.0 * angle >= PI * 2.0) {
            -PI to PI
        } else {
            (longitude - angle) to (longitude + angle)
        }
        return GeoBBoxFactory.makeGeoBBox(planetModel, PI * 0.5, -PI * 0.5, newLeftLon, newRightLon)
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        plane.evaluateIsZero(x, y, z) && boundingPlane.isWithin(x, y, z)

    override fun getRadius(): Double = PI * 0.5

    override fun getCenter(): GeoPoint = interiorPoint

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean = plane.intersects(planetModel, this.plane, notablePoints, planePoints, bounds, boundingPlane)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(plane, planePoints, boundingPlane)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .addVerticalPlane(planetModel, longitude, plane, boundingPlane)
            .addPoint(planetModel.NORTH_POLE)
            .addPoint(planetModel.SOUTH_POLE)
    }

    override fun getRelationship(shape: GeoShape): Int = when {
        intersects(shape) -> GeoArea.OVERLAPS
        shape.isWithin(interiorPoint) -> GeoArea.CONTAINS
        else -> GeoArea.DISJOINT
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val dist = distanceStyle.computeDistance(planetModel, plane, x, y, z, boundingPlane)
        val northDist = distanceStyle.computeDistance(planetModel.NORTH_POLE, x, y, z)
        val southDist = distanceStyle.computeDistance(planetModel.SOUTH_POLE, x, y, z)
        return min(dist, min(northDist, southDist))
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoDegenerateLongitudeSlice) return false
        return super.equals(other) && other.longitude == longitude
    }

    override fun hashCode(): Int {
        val temp = longitude.toBits()
        return 31 * super.hashCode() + (temp xor (temp ushr 32)).toInt()
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, longitude)
    }

    override fun toString(): String =
        "GeoDegenerateLongitudeSlice: {planetmodel=$planetModel, longitude=$longitude(${longitude * 180.0 / PI})}"
}
