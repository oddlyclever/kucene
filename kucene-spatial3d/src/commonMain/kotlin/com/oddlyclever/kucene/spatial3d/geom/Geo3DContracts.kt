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
import kotlin.math.acos

/**
 * Utility math helpers for Geo3D computations.
 */
public object Tools {
    /**
     * Resilient inverse cosine clamping inputs slightly outside `[-1.0, 1.0]` due to floating-point
     * rounding instead of yielding [Double.NaN].
     */
    public fun safeAcos(value: Double): Double {
        val clamped = when {
            value > 1.0 -> 1.0
            value < -1.0 -> -1.0
            else -> value
        }
        return acos(clamped)
    }
}

/**
 * Contract for determining whether a 3D point or vector is within a geometric region.
 */
public interface Membership {
    /**
     * Check if [point] is within this region.
     */
    public fun isWithin(point: Vector): Boolean = isWithin(point.x, point.y, point.z)

    /**
     * Check if `(x, y, z)` is within this region.
     */
    public fun isWithin(x: Double, y: Double, z: Double): Boolean
}

/**
 * Contract for shapes that can report spatial or coordinate bounds into a [Bounds] accumulator.
 */
public interface Bounded {
    /**
     * Populate [bounds] with the extents of this shape.
     */
    public fun getBounds(bounds: Bounds)
}

/**
 * Contract for Geo3D objects anchored to a specific [PlanetModel].
 */
public interface PlanetObject : SerializableObject {
    /**
     * Return the [PlanetModel] associated with this object.
     */
    public fun getPlanetModel(): PlanetModel
}

/**
 * Base class for Geo3D objects carrying a [planetModel] reference.
 */
public abstract class BasePlanetObject(
    /** Planet model shared by this object. */
    @JvmField protected val planetModel: PlanetModel,
) : PlanetObject {
    override fun getPlanetModel(): PlanetModel = planetModel

    override fun write(output: DataOutput) {
        throw UnsupportedOperationException()
    }

    override fun hashCode(): Int = planetModel.hashCode()

    override fun equals(other: Any?): Boolean {
        if (other !is BasePlanetObject) return false
        return planetModel == other.planetModel
    }
}

/**
 * Generic interface for bounded Geo3D objects that know their planet model and membership.
 */
public interface GeoBounds : Bounded, Membership, PlanetObject

/**
 * Generic interface representing a 3D geographic shape on a planet surface.
 */
public interface GeoShape : GeoBounds {
    /**
     * Return sample points on distinct exterior boundary edges of this shape.
     */
    public fun getEdgePoints(): Array<GeoPoint>

    /**
     * Return `true` if [plane] intersects any boundary edge of this shape within [bounds],
     * using [notablePoints] to disambiguate identical planes.
     */
    public fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean
}

/**
 * Distance measurement from points strictly inside a shape. Returns [Double.POSITIVE_INFINITY]
 * when queried for points outside the shape.
 */
public interface GeoDistance : Membership {
    /**
     * Compute this shape's internal distance to [point] using [distanceStyle].
     */
    public fun computeDistance(distanceStyle: DistanceStyle, point: GeoPoint): Double =
        computeDistance(distanceStyle, point.x, point.y, point.z)

    /**
     * Compute this shape's internal distance to `(x, y, z)` using [distanceStyle].
     */
    public fun computeDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double

    /**
     * Compute the delta distance required to include [point] along the shape's length.
     */
    public fun computeDeltaDistance(distanceStyle: DistanceStyle, point: GeoPoint): Double =
        computeDeltaDistance(distanceStyle, point.x, point.y, point.z)

    /**
     * Compute the delta distance required to include `(x, y, z)` along the shape's length.
     */
    public fun computeDeltaDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double = computeDistance(distanceStyle, x, y, z) * 2.0
}

/**
 * Distance measurement from points outside a shape. Returns `0.0` for points within the shape.
 */
public interface GeoOutsideDistance : Membership {
    /**
     * Compute this shape's outside distance to [point] using [distanceStyle].
     */
    public fun computeOutsideDistance(distanceStyle: DistanceStyle, point: GeoPoint): Double =
        computeOutsideDistance(distanceStyle, point.x, point.y, point.z)

    /**
     * Compute this shape's outside distance to `(x, y, z)` using [distanceStyle].
     */
    public fun computeOutsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double
}

/**
 * Contract for bounded regions that expose a circumscribing circle radius and center.
 */
public interface GeoSizeable {
    /** Radius of a circle into which this region can be inscribed. */
    public fun getRadius(): Double

    /** Center of a circle into which this region will be inscribed. */
    public fun getCenter(): GeoPoint
}

/**
 * Shape supporting both boundary intersection and outside distance computations.
 */
public interface GeoMembershipShape : GeoShape, GeoOutsideDistance

/**
 * Region capable of computing its spatial relationship to an arbitrary [GeoShape].
 */
public interface GeoArea : Membership {
    /**
     * Compute how [shape] relates to this area: one of [CONTAINS], [WITHIN], [OVERLAPS], or
     * [DISJOINT].
     */
    public fun getRelationship(shape: GeoShape): Int

    public companion object {
        /** The referenced shape contains this area. */
        public const val CONTAINS: Int = 0

        /** The referenced shape is within this area. */
        public const val WITHIN: Int = 1

        /** The referenced shape overlaps this area. */
        public const val OVERLAPS: Int = 2

        /** The referenced shape has no relation to this area. */
        public const val DISJOINT: Int = 3
    }
}

/**
 * Shape implementing both [GeoMembershipShape] and [GeoArea] spatial relationship tests.
 */
public interface GeoAreaShape : GeoMembershipShape, GeoArea {
    /**
     * Return `true` if [geoShape] intersects any boundary edge of this shape.
     */
    public fun intersects(geoShape: GeoShape): Boolean
}

/**
 * Shape implementing [GeoAreaShape], [GeoDistance], and distance-based bound computation.
 */
public interface GeoDistanceShape : GeoAreaShape, GeoDistance {
    /**
     * Populate [bounds] for points within [distanceValue] of this shape using [distanceStyle].
     */
    public fun getDistanceBounds(
        bounds: Bounds,
        distanceStyle: DistanceStyle,
        distanceValue: Double,
    )
}

/**
 * Base class for [GeoBounds] implementations providing planet-pole bounds checks.
 */
public abstract class GeoBaseBounds(planetModel: PlanetModel) : BasePlanetObject(planetModel), GeoBounds {
    override fun getBounds(bounds: Bounds) {
        if (isWithin(planetModel.NORTH_POLE)) {
            bounds.noTopLatitudeBound().noLongitudeBound().addPoint(planetModel.NORTH_POLE)
        }
        if (isWithin(planetModel.SOUTH_POLE)) {
            bounds.noBottomLatitudeBound().noLongitudeBound().addPoint(planetModel.SOUTH_POLE)
        }
        if (isWithin(planetModel.MIN_X_POLE)) {
            bounds.addPoint(planetModel.MIN_X_POLE)
        }
        if (isWithin(planetModel.MAX_X_POLE)) {
            bounds.addPoint(planetModel.MAX_X_POLE)
        }
        if (isWithin(planetModel.MIN_Y_POLE)) {
            bounds.addPoint(planetModel.MIN_Y_POLE)
        }
        if (isWithin(planetModel.MAX_Y_POLE)) {
            bounds.addPoint(planetModel.MAX_Y_POLE)
        }
    }
}

/**
 * Base class for [GeoShape] implementations.
 */
public abstract class GeoBaseShape(planetModel: PlanetModel) : GeoBaseBounds(planetModel), GeoShape

/**
 * Base class for [GeoMembershipShape] implementations delegating outside distance when not within.
 */
public abstract class GeoBaseMembershipShape(
    planetModel: PlanetModel,
) : GeoBaseShape(planetModel), GeoMembershipShape {
    override fun isWithin(point: Vector): Boolean = isWithin(point.x, point.y, point.z)

    override fun computeOutsideDistance(distanceStyle: DistanceStyle, point: GeoPoint): Double =
        computeOutsideDistance(distanceStyle, point.x, point.y, point.z)

    override fun computeOutsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        if (isWithin(x, y, z)) {
            return 0.0
        }
        return outsideDistance(distanceStyle, x, y, z)
    }

    /**
     * Compute distance from `(x, y, z)` to this shape when known to lie outside the shape.
     */
    protected abstract fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double
}

/**
 * Base class for [GeoAreaShape] implementations providing default [getRelationship] logic.
 */
public abstract class GeoBaseAreaShape(
    planetModel: PlanetModel,
) : GeoBaseMembershipShape(planetModel), GeoAreaShape {
    /**
     * Determine whether all, some, or none of [geoShape]'s edge points fall inside this shape.
     */
    protected fun isShapeInsideGeoAreaShape(geoShape: GeoShape): Int {
        var foundOutside = false
        var foundInside = false
        for (p in geoShape.getEdgePoints()) {
            if (isWithin(p)) {
                foundInside = true
            } else {
                foundOutside = true
            }
            if (foundInside && foundOutside) {
                return SOME_INSIDE
            }
        }
        if (!foundInside && !foundOutside) return NONE_INSIDE
        if (foundInside && !foundOutside) return ALL_INSIDE
        return NONE_INSIDE
    }

    /**
     * Determine whether all, some, or none of this shape's edge points fall inside [geoShape].
     */
    protected fun isGeoAreaShapeInsideShape(geoShape: GeoShape): Int {
        var foundOutside = false
        var foundInside = false
        for (p in getEdgePoints()) {
            if (geoShape.isWithin(p)) {
                foundInside = true
            } else {
                foundOutside = true
            }
            if (foundInside && foundOutside) {
                return SOME_INSIDE
            }
        }
        if (!foundInside && !foundOutside) return NONE_INSIDE
        if (foundInside && !foundOutside) return ALL_INSIDE
        return NONE_INSIDE
    }

    override fun getRelationship(shape: GeoShape): Int {
        require(shape.getPlanetModel() == planetModel) {
            "Cannot relate shapes with different planet models."
        }
        val insideGeoAreaShape = isShapeInsideGeoAreaShape(shape)
        if (insideGeoAreaShape == SOME_INSIDE) {
            return GeoArea.OVERLAPS
        }

        val insideShape = isGeoAreaShapeInsideShape(shape)
        if (insideShape == SOME_INSIDE) {
            return GeoArea.OVERLAPS
        }

        if (insideGeoAreaShape == ALL_INSIDE && insideShape == ALL_INSIDE) {
            return GeoArea.OVERLAPS
        }

        if (intersects(shape)) {
            return GeoArea.OVERLAPS
        }

        if (insideGeoAreaShape == ALL_INSIDE) {
            return GeoArea.WITHIN
        }

        if (insideShape == ALL_INSIDE) {
            return GeoArea.CONTAINS
        }

        return GeoArea.DISJOINT
    }

    protected companion object {
        /** All edge points are inside. */
        public const val ALL_INSIDE: Int = 0

        /** Some edge points are inside and some outside. */
        public const val SOME_INSIDE: Int = 1

        /** No edge points are inside. */
        public const val NONE_INSIDE: Int = 2
    }
}

/**
 * Base class for [GeoDistanceShape] implementations.
 */
public abstract class GeoBaseDistanceShape(
    planetModel: PlanetModel,
) : GeoBaseAreaShape(planetModel), GeoDistanceShape {
    override fun isWithin(point: Vector): Boolean = isWithin(point.x, point.y, point.z)

    override fun computeDistance(distanceStyle: DistanceStyle, point: GeoPoint): Double =
        computeDistance(distanceStyle, point.x, point.y, point.z)

    override fun computeDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        if (!isWithin(x, y, z)) {
            return Double.POSITIVE_INFINITY
        }
        return distance(distanceStyle, x, y, z)
    }

    /**
     * Compute distance from `(x, y, z)` to this shape when known to lie inside the shape.
     */
    protected abstract fun distance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double

    override fun computeDeltaDistance(distanceStyle: DistanceStyle, point: GeoPoint): Double =
        computeDeltaDistance(distanceStyle, point.x, point.y, point.z)

    override fun computeDeltaDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        if (!isWithin(x, y, z)) {
            return Double.POSITIVE_INFINITY
        }
        return deltaDistance(distanceStyle, x, y, z)
    }

    /**
     * Compute delta distance from `(x, y, z)` to this shape when known to lie inside the shape.
     */
    protected open fun deltaDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double = distance(distanceStyle, x, y, z) * 2.0

    override fun getDistanceBounds(
        bounds: Bounds,
        distanceStyle: DistanceStyle,
        distanceValue: Double,
    ) {
        if (distanceValue == Double.POSITIVE_INFINITY) {
            getBounds(bounds)
            return
        }
        distanceBounds(bounds, distanceStyle, distanceValue)
    }

    /**
     * Compute bounds when [distanceValue] is finite.
     */
    protected abstract fun distanceBounds(
        bounds: Bounds,
        distanceStyle: DistanceStyle,
        distanceValue: Double,
    )
}
