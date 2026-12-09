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
import kotlin.math.sqrt

/**
 * Strategy interface for computing point-to-point and plane-to-point distances in 3D space.
 */
public interface DistanceStyle {
    /** Compute distance from [point1] to [point2]. */
    public fun computeDistance(point1: GeoPoint, point2: GeoPoint): Double =
        computeDistance(point1, point2.x, point2.y, point2.z)

    /** Compute distance from [point1] to `(x2, y2, z2)`. */
    public fun computeDistance(
        point1: GeoPoint,
        x2: Double,
        y2: Double,
        z2: Double,
    ): Double

    /** Compute distance from bounded [plane] on [planetModel] to [point]. */
    public fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        point: GeoPoint,
        vararg bounds: Membership,
    ): Double = computeDistance(planetModel, plane, point.x, point.y, point.z, *bounds)

    /** Compute distance from bounded [plane] on [planetModel] to `(x, y, z)`. */
    public fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        x: Double,
        y: Double,
        z: Double,
        vararg bounds: Membership,
    ): Double

    /** Convert a computed [distance] into a form suitable for additive aggregation. */
    public fun toAggregationForm(distance: Double): Double = distance

    /** Aggregate distances already converted via [toAggregationForm]. */
    public fun aggregateDistances(vararg distances: Double): Double {
        var rval = 0.0
        for (distance in distances) {
            rval += distance
        }
        return rval
    }

    /** Convert an [aggregateDistance] back out of aggregation form. */
    public fun fromAggregationForm(aggregateDistance: Double): Double = aggregateDistance

    /**
     * Find zero, one, or two points on [plane] within [bounds] at [distanceValue] from
     * [startPoint].
     */
    public fun findDistancePoints(
        planetModel: PlanetModel,
        distanceValue: Double,
        startPoint: GeoPoint,
        plane: Plane,
        vararg bounds: Membership,
    ): Array<GeoPoint>

    /** Find the minimum arc distance represented by [distanceValue] on [planetModel]. */
    public fun findMinimumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double

    /** Find the maximum arc distance represented by [distanceValue] on [planetModel]. */
    public fun findMaximumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double

    public companion object {
        /** Shared [ArcDistance] calculator. */
        @JvmField public val ARC: ArcDistance = ArcDistance.INSTANCE

        /** Shared [LinearDistance] calculator. */
        @JvmField public val LINEAR: LinearDistance = LinearDistance.INSTANCE

        /** Shared [LinearSquaredDistance] calculator. */
        @JvmField public val LINEAR_SQUARED: LinearSquaredDistance = LinearSquaredDistance.INSTANCE

        /** Shared [NormalDistance] calculator. */
        @JvmField public val NORMAL: NormalDistance = NormalDistance.INSTANCE

        /** Shared [NormalSquaredDistance] calculator. */
        @JvmField public val NORMAL_SQUARED: NormalSquaredDistance = NormalSquaredDistance.INSTANCE
    }
}

/**
 * Angular arc distance calculator in radians.
 */
public class ArcDistance public constructor() : DistanceStyle {
    override fun computeDistance(point1: GeoPoint, point2: GeoPoint): Double =
        point1.arcDistance(point2)

    override fun computeDistance(
        point1: GeoPoint,
        x2: Double,
        y2: Double,
        z2: Double,
    ): Double = point1.arcDistance(x2, y2, z2)

    override fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        point: GeoPoint,
        vararg bounds: Membership,
    ): Double = plane.arcDistance(planetModel, point, *bounds)

    override fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        x: Double,
        y: Double,
        z: Double,
        vararg bounds: Membership,
    ): Double = plane.arcDistance(planetModel, x, y, z, *bounds)

    override fun findDistancePoints(
        planetModel: PlanetModel,
        distanceValue: Double,
        startPoint: GeoPoint,
        plane: Plane,
        vararg bounds: Membership,
    ): Array<GeoPoint> = plane.findArcDistancePoints(planetModel, distanceValue, startPoint, *bounds)

    override fun findMinimumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double =
        distanceValue

    override fun findMaximumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double =
        distanceValue

    public companion object {
        /** Singleton instance of [ArcDistance]. */
        @JvmField public val INSTANCE: ArcDistance = ArcDistance()
    }
}

/**
 * Straight-line Euclidean chord distance calculator.
 */
public class LinearDistance public constructor() : DistanceStyle {
    override fun computeDistance(point1: GeoPoint, point2: GeoPoint): Double =
        point1.linearDistance(point2)

    override fun computeDistance(
        point1: GeoPoint,
        x2: Double,
        y2: Double,
        z2: Double,
    ): Double = point1.linearDistance(x2, y2, z2)

    override fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        point: GeoPoint,
        vararg bounds: Membership,
    ): Double = plane.linearDistance(planetModel, point, *bounds)

    override fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        x: Double,
        y: Double,
        z: Double,
        vararg bounds: Membership,
    ): Double = plane.linearDistance(planetModel, x, y, z, *bounds)

    override fun findDistancePoints(
        planetModel: PlanetModel,
        distanceValue: Double,
        startPoint: GeoPoint,
        plane: Plane,
        vararg bounds: Membership,
    ): Array<GeoPoint> =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    override fun findMinimumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    override fun findMaximumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    public companion object {
        /** Singleton instance of [LinearDistance]. */
        @JvmField public val INSTANCE: LinearDistance = LinearDistance()
    }
}

/**
 * Squared Euclidean chord distance calculator.
 */
public class LinearSquaredDistance public constructor() : DistanceStyle {
    override fun computeDistance(point1: GeoPoint, point2: GeoPoint): Double =
        point1.linearDistanceSquared(point2)

    override fun computeDistance(
        point1: GeoPoint,
        x2: Double,
        y2: Double,
        z2: Double,
    ): Double = point1.linearDistanceSquared(x2, y2, z2)

    override fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        point: GeoPoint,
        vararg bounds: Membership,
    ): Double = plane.linearDistanceSquared(planetModel, point, *bounds)

    override fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        x: Double,
        y: Double,
        z: Double,
        vararg bounds: Membership,
    ): Double = plane.linearDistanceSquared(planetModel, x, y, z, *bounds)

    override fun toAggregationForm(distance: Double): Double = sqrt(distance)

    override fun fromAggregationForm(aggregateDistance: Double): Double =
        aggregateDistance * aggregateDistance

    override fun findDistancePoints(
        planetModel: PlanetModel,
        distanceValue: Double,
        startPoint: GeoPoint,
        plane: Plane,
        vararg bounds: Membership,
    ): Array<GeoPoint> =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    override fun findMinimumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    override fun findMaximumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    public companion object {
        /** Singleton instance of [LinearSquaredDistance]. */
        @JvmField public val INSTANCE: LinearSquaredDistance = LinearSquaredDistance()
    }
}

/**
 * Perpendicular (normal) distance calculator.
 */
public class NormalDistance public constructor() : DistanceStyle {
    override fun computeDistance(point1: GeoPoint, point2: GeoPoint): Double =
        point1.normalDistance(point2)

    override fun computeDistance(
        point1: GeoPoint,
        x2: Double,
        y2: Double,
        z2: Double,
    ): Double = point1.normalDistance(x2, y2, z2)

    override fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        point: GeoPoint,
        vararg bounds: Membership,
    ): Double = plane.normalDistance(point, *bounds)

    override fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        x: Double,
        y: Double,
        z: Double,
        vararg bounds: Membership,
    ): Double = plane.normalDistance(x, y, z, *bounds)

    override fun findDistancePoints(
        planetModel: PlanetModel,
        distanceValue: Double,
        startPoint: GeoPoint,
        plane: Plane,
        vararg bounds: Membership,
    ): Array<GeoPoint> =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    override fun findMinimumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    override fun findMaximumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    public companion object {
        /** Singleton instance of [NormalDistance]. */
        @JvmField public val INSTANCE: NormalDistance = NormalDistance()
    }
}

/**
 * Squared perpendicular (normal) distance calculator.
 */
public class NormalSquaredDistance public constructor() : DistanceStyle {
    override fun computeDistance(point1: GeoPoint, point2: GeoPoint): Double =
        point1.normalDistanceSquared(point2)

    override fun computeDistance(
        point1: GeoPoint,
        x2: Double,
        y2: Double,
        z2: Double,
    ): Double = point1.normalDistanceSquared(x2, y2, z2)

    override fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        point: GeoPoint,
        vararg bounds: Membership,
    ): Double = plane.normalDistanceSquared(point, *bounds)

    override fun computeDistance(
        planetModel: PlanetModel,
        plane: Plane,
        x: Double,
        y: Double,
        z: Double,
        vararg bounds: Membership,
    ): Double = plane.normalDistanceSquared(x, y, z, *bounds)

    override fun toAggregationForm(distance: Double): Double = sqrt(distance)

    override fun fromAggregationForm(aggregateDistance: Double): Double =
        aggregateDistance * aggregateDistance

    override fun findDistancePoints(
        planetModel: PlanetModel,
        distanceValue: Double,
        startPoint: GeoPoint,
        plane: Plane,
        vararg bounds: Membership,
    ): Array<GeoPoint> =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    override fun findMinimumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    override fun findMaximumArcDistance(planetModel: PlanetModel, distanceValue: Double): Double =
        throw IllegalStateException("Reverse mapping not implemented for this distance metric")

    public companion object {
        /** Singleton instance of [NormalSquaredDistance]. */
        @JvmField public val INSTANCE: NormalSquaredDistance = NormalSquaredDistance()
    }
}
