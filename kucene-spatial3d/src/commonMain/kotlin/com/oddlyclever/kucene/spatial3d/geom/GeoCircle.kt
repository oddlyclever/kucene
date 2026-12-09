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
import kotlin.math.PI
import kotlin.math.abs

/**
 * Interface representing a circular region on a planet surface.
 */
public interface GeoCircle : GeoDistanceShape, GeoSizeable

/**
 * Shared base class for [GeoCircle] implementations.
 */
public abstract class GeoBaseCircle(planetModel: PlanetModel) :
    GeoBaseDistanceShape(planetModel), GeoCircle

/**
 * Degenerate single-point shape implementing both [GeoCircle] and [GeoBBox].
 */
public interface GeoPointShape : GeoCircle, GeoBBox

/**
 * Factory for creating [GeoPointShape] instances.
 */
public object GeoPointShapeFactory {
    /** Create a [GeoPointShape] at radian coordinates `(lat, lon)` on [planetModel]. */
    public fun makeGeoPointShape(
        planetModel: PlanetModel,
        lat: Double,
        lon: Double,
    ): GeoPointShape = GeoDegeneratePoint(planetModel, lat, lon)
}

/**
 * Factory for creating [GeoCircle] instances.
 */
public object GeoCircleFactory {
    /**
     * Create a planar-cut [GeoCircle] around `(latitude, longitude)` with angular radius
     * [cutoffAngle] (elliptical in general ellipsoidal models; degenerate point below resolution).
     */
    public fun makeGeoCircle(
        planetModel: PlanetModel,
        latitude: Double,
        longitude: Double,
        cutoffAngle: Double,
    ): GeoCircle {
        if (cutoffAngle < Vector.MINIMUM_ANGULAR_RESOLUTION) {
            return GeoDegeneratePoint(planetModel, latitude, longitude)
        }
        return GeoStandardCircle(planetModel, latitude, longitude, cutoffAngle)
    }

    /**
     * Create a surface-distance [GeoCircle] around `(latitude, longitude)` with Vincenty surface
     * [radius] in adjusted radians and linear plane-approximation [accuracy].
     */
    public fun makeExactGeoCircle(
        planetModel: PlanetModel,
        latitude: Double,
        longitude: Double,
        radius: Double,
        accuracy: Double,
    ): GeoCircle {
        if (radius < Vector.MINIMUM_ANGULAR_RESOLUTION) {
            return GeoDegeneratePoint(planetModel, latitude, longitude)
        }
        return GeoExactCircle(planetModel, latitude, longitude, radius, accuracy)
    }
}

/**
 * Planar-cut circular/elliptical area with a [center] and [cutoffAngle].
 */
internal class GeoStandardCircle(
    planetModel: PlanetModel,
    lat: Double,
    lon: Double,
    private val cutoffAngle: Double,
) : GeoBaseCircle(planetModel) {
    private val center: GeoPoint
    private val circlePlane: SidedPlane?
    private val edgePoints: Array<GeoPoint>

    init {
        if (lat < -PI * 0.5 || lat > PI * 0.5) {
            throw IllegalArgumentException("Latitude out of bounds")
        }
        if (lon < -PI || lon > PI) {
            throw IllegalArgumentException("Longitude out of bounds")
        }
        if (cutoffAngle < 0.0 || cutoffAngle > PI) {
            throw IllegalArgumentException("Cutoff angle out of bounds")
        }
        if (cutoffAngle < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("Cutoff angle cannot be effectively zero")
        }
        center = GeoPoint(planetModel, lat, lon)

        var upperLat = lat + cutoffAngle
        var upperLon = lon
        if (upperLat > PI * 0.5) {
            upperLon += PI
            if (upperLon > PI) upperLon -= 2.0 * PI
            upperLat = PI - upperLat
        }
        var lowerLat = lat - cutoffAngle
        var lowerLon = lon
        if (lowerLat < -PI * 0.5) {
            lowerLon += PI
            if (lowerLon > PI) lowerLon -= 2.0 * PI
            lowerLat = -PI - lowerLat
        }
        val upperPoint = GeoPoint(planetModel, upperLat, upperLon)
        val lowerPoint = GeoPoint(planetModel, lowerLat, lowerLon)

        if (abs(cutoffAngle - PI) < Vector.MINIMUM_RESOLUTION) {
            circlePlane = null
            edgePoints = emptyArray()
        } else {
            val normalPlane = Plane.constructNormalizedZPlane(upperPoint, lowerPoint, center)
                ?: throw IllegalArgumentException(
                    "Couldn't construct normal plane for circle at lat=$lat, lon=$lon",
                )
            val plane = SidedPlane.constructNormalizedPerpendicularSidedPlane(
                center, normalPlane, upperPoint, lowerPoint,
            ) ?: throw IllegalArgumentException(
                "Couldn't construct circle plane, probably too small? Cutoff angle = $cutoffAngle; " +
                    "upperPoint = $upperPoint; lowerPoint = $lowerPoint",
            )
            val recomputedIntersectionPoint = plane.getSampleIntersectionPoint(planetModel, normalPlane)
                ?: throw IllegalArgumentException(
                    "Couldn't construct intersection point, probably circle too small? Plane = $plane",
                )
            circlePlane = plane
            edgePoints = arrayOf(recomputedIntersectionPoint)
        }
    }

    override fun getRadius(): Double = cutoffAngle

    override fun getCenter(): GeoPoint = center

    override fun distance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double = distanceStyle.computeDistance(center, x, y, z)

    override fun distanceBounds(
        bounds: Bounds,
        distanceStyle: DistanceStyle,
        distanceValue: Double,
    ) {
        getBounds(bounds)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val plane = circlePlane ?: return 0.0
        return distanceStyle.computeDistance(planetModel, plane, x, y, z)
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean {
        val plane = circlePlane ?: return true
        return plane.isWithin(x, y, z)
    }

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean {
        val cp = circlePlane ?: return false
        return cp.intersects(planetModel, plane, notablePoints, circlePoints, bounds)
    }

    override fun intersects(geoShape: GeoShape): Boolean {
        val cp = circlePlane ?: return false
        return geoShape.intersects(cp, circlePoints)
    }

    override fun getRelationship(shape: GeoShape): Int {
        if (circlePlane == null) {
            return if (shape.getEdgePoints().isNotEmpty()) GeoArea.WITHIN else GeoArea.OVERLAPS
        }
        return super.getRelationship(shape)
    }

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        val cp = circlePlane ?: return
        bounds.addPoint(center)
        bounds.addPlane(planetModel, cp)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoStandardCircle) return false
        return super.equals(other) && other.center == center && other.cutoffAngle == cutoffAngle
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + center.hashCode()
        val temp = cutoffAngle.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, center.getLatitude())
        SerializableObject.writeDouble(output, center.getLongitude())
        SerializableObject.writeDouble(output, cutoffAngle)
    }

    override fun toString(): String =
        "GeoStandardCircle: {planetmodel=$planetModel, center=$center, " +
            "radius=$cutoffAngle(${cutoffAngle * 180.0 / PI})}"

    private companion object {
        private val circlePoints: Array<GeoPoint> = emptyArray()
    }
}

/**
 * Vincenty surface-distance circle approximated by adaptive planar sectors within [accuracy].
 */
internal class GeoExactCircle(
    planetModel: PlanetModel,
    lat: Double,
    lon: Double,
    private val radius: Double,
    accuracy: Double,
) : GeoBaseCircle(planetModel) {
    private val center: GeoPoint
    private val actualAccuracy: Double =
        if (accuracy < Vector.MINIMUM_RESOLUTION) Vector.MINIMUM_RESOLUTION else accuracy
    private val edgePoints: Array<GeoPoint>
    private val circleSlices: MutableList<CircleSlice> = ArrayList()

    init {
        if (lat < -PI * 0.5 || lat > PI * 0.5) {
            throw IllegalArgumentException("Latitude out of bounds")
        }
        if (lon < -PI || lon > PI) {
            throw IllegalArgumentException("Longitude out of bounds")
        }
        if (radius < 0.0) {
            throw IllegalArgumentException("Radius out of bounds")
        }
        if (radius < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("Radius cannot be effectively zero")
        }
        if (planetModel.minimumPoleDistance - radius < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException(
                "Radius out of bounds. It cannot be bigger than ${planetModel.minimumPoleDistance} for this planet model",
            )
        }

        center = GeoPoint(planetModel, lat, lon)
        val slices = ArrayList<ApproximationSlice>(100)
        val northPoint = planetModel.surfacePointOnBearing(center, radius, 0.0)
        val southPoint = planetModel.surfacePointOnBearing(center, radius, PI)
        val eastPoint = planetModel.surfacePointOnBearing(center, radius, PI * 0.5)
        val westPoint = planetModel.surfacePointOnBearing(center, radius, PI * 1.5)

        val edgePoint: GeoPoint
        if (planetModel.zScaling > planetModel.xyScaling) {
            slices.add(ApproximationSlice(center, eastPoint, PI * 0.5, westPoint, PI * -0.5, northPoint, 0.0, true))
            slices.add(ApproximationSlice(center, westPoint, PI * 1.5, eastPoint, PI * 0.5, southPoint, PI, true))
            edgePoint = eastPoint
        } else {
            slices.add(ApproximationSlice(center, northPoint, 0.0, southPoint, PI, eastPoint, PI * 0.5, true))
            slices.add(ApproximationSlice(center, southPoint, PI, northPoint, PI * 2.0, westPoint, PI * 1.5, true))
            edgePoint = northPoint
        }

        while (slices.isNotEmpty()) {
            val thisSlice = slices.removeAt(slices.size - 1)
            val interp1Bearing = (thisSlice.point1Bearing + thisSlice.middlePointBearing) * 0.5
            val interp1 = planetModel.surfacePointOnBearing(center, radius, interp1Bearing)
            val interp2Bearing = (thisSlice.point2Bearing + thisSlice.middlePointBearing) * 0.5
            val interp2 = planetModel.surfacePointOnBearing(center, radius, interp2Bearing)

            if (!thisSlice.mustSplit &&
                abs(thisSlice.plane.evaluate(interp1)) < actualAccuracy &&
                abs(thisSlice.plane.evaluate(interp2)) < actualAccuracy
            ) {
                circleSlices.add(
                    CircleSlice(
                        thisSlice.plane,
                        thisSlice.endPoint1,
                        thisSlice.endPoint2,
                        center,
                        thisSlice.middlePoint,
                    ),
                )
            } else {
                slices.add(
                    ApproximationSlice(
                        center,
                        thisSlice.endPoint1,
                        thisSlice.point1Bearing,
                        thisSlice.middlePoint,
                        thisSlice.middlePointBearing,
                        interp1,
                        interp1Bearing,
                        false,
                    ),
                )
                slices.add(
                    ApproximationSlice(
                        center,
                        thisSlice.middlePoint,
                        thisSlice.middlePointBearing,
                        thisSlice.endPoint2,
                        thisSlice.point2Bearing,
                        interp2,
                        interp2Bearing,
                        false,
                    ),
                )
            }
        }

        edgePoints = arrayOf(edgePoint)
    }

    override fun getRadius(): Double = radius

    override fun getCenter(): GeoPoint = center

    override fun distance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double = distanceStyle.computeDistance(center, x, y, z)

    override fun distanceBounds(
        bounds: Bounds,
        distanceStyle: DistanceStyle,
        distanceValue: Double,
    ) {
        getBounds(bounds)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        var best = Double.POSITIVE_INFINITY
        for (slice in circleSlices) {
            val dist = distanceStyle.computeDistance(planetModel, slice.circlePlane, x, y, z, slice.plane1, slice.plane2)
            if (dist < best) {
                best = dist
            }
        }
        return best
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean {
        for (slice in circleSlices) {
            if (slice.circlePlane.isWithin(x, y, z) &&
                slice.plane1.isWithin(x, y, z) &&
                slice.plane2.isWithin(x, y, z)
            ) {
                return true
            }
        }
        return false
    }

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean {
        for (slice in circleSlices) {
            if (slice.circlePlane.intersects(
                    planetModel, plane, notablePoints, slice.notableEdgePoints, bounds, slice.plane1, slice.plane2,
                )
            ) {
                return true
            }
        }
        return false
    }

    override fun intersects(geoShape: GeoShape): Boolean {
        for (slice in circleSlices) {
            if (geoShape.intersects(slice.circlePlane, slice.notableEdgePoints, slice.plane1, slice.plane2)) {
                return true
            }
        }
        return false
    }

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds.addPoint(center)
        for (slice in circleSlices) {
            bounds.addPlane(planetModel, slice.circlePlane, slice.plane1, slice.plane2)
            for (point in slice.notableEdgePoints) {
                bounds.addPoint(point)
            }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoExactCircle) return false
        return super.equals(other) &&
            other.center == center &&
            other.radius == radius &&
            other.actualAccuracy == actualAccuracy
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + center.hashCode()
        var temp = radius.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        temp = actualAccuracy.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, center.getLatitude())
        SerializableObject.writeDouble(output, center.getLongitude())
        SerializableObject.writeDouble(output, radius)
        SerializableObject.writeDouble(output, actualAccuracy)
    }

    override fun toString(): String =
        "GeoExactCircle: {planetmodel=$planetModel, center=$center, radius=$radius(${radius * 180.0 / PI}), accuracy=$actualAccuracy}"

    private class ApproximationSlice(
        center: GeoPoint,
        val endPoint1: GeoPoint,
        val point1Bearing: Double,
        val endPoint2: GeoPoint,
        val point2Bearing: Double,
        val middlePoint: GeoPoint,
        val middlePointBearing: Double,
        val mustSplit: Boolean,
    ) {
        val plane: SidedPlane

        init {
            val constructed = SidedPlane.constructNormalizedThreePointSidedPlane(
                center, endPoint1, endPoint2, middlePoint,
            ) ?: throw IllegalArgumentException(
                "Either circle is too small or accuracy is too high; could not construct a plane with " +
                    "endPoint1=$endPoint1 bearing $point1Bearing, endPoint2=$endPoint2 bearing $point2Bearing, " +
                    "middle=$middlePoint bearing $middlePointBearing",
            )
            if (constructed.isWithin(-center.x, -center.y, -center.z)) {
                throw IllegalArgumentException(
                    "Could not construct a valid plane for this planet model with " +
                        "endPoint1=$endPoint1 bearing $point1Bearing, endPoint2=$endPoint2 bearing $point2Bearing, " +
                        "middle=$middlePoint bearing $middlePointBearing",
                )
            }
            plane = constructed
        }
    }

    private class CircleSlice(
        val circlePlane: SidedPlane,
        endPoint1: GeoPoint,
        endPoint2: GeoPoint,
        center: GeoPoint,
        check: GeoPoint,
    ) {
        val plane1: SidedPlane = SidedPlane(check, endPoint1, center)
        val plane2: SidedPlane = SidedPlane(check, endPoint2, center)
        val notableEdgePoints: Array<GeoPoint> = arrayOf(endPoint1, endPoint2)
    }
}
