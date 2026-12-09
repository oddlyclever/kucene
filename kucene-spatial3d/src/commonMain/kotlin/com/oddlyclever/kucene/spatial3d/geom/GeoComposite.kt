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

/**
 * Base class for composite [GeoShape] containers aggregating multiple member shapes of type [T].
 */
public abstract class GeoBaseCompositeShape<T : GeoShape>(
    planetModel: PlanetModel,
) : BasePlanetObject(planetModel), GeoShape {
    /** Underlying mutable list of member shapes. */
    @JvmField protected val shapes: MutableList<T> = ArrayList()

    /** Append [shape] to this composite after verifying its [PlanetModel] matches. */
    public fun addShape(shape: T) {
        if (shape.getPlanetModel() != planetModel) {
            throw IllegalArgumentException(
                "Cannot add a shape into a composite with different planet models.",
            )
        }
        shapes.add(shape)
    }

    /** Return the number of member shapes in this composite. */
    public fun size(): Int = shapes.size

    /** Return the member shape at [index]. */
    public fun getShape(index: Int): T = shapes[index]

    override fun isWithin(point: Vector): Boolean = isWithin(point.x, point.y, point.z)

    override fun isWithin(x: Double, y: Double, z: Double): Boolean {
        for (shape in shapes) {
            if (shape.isWithin(x, y, z)) {
                return true
            }
        }
        return false
    }

    override fun getEdgePoints(): Array<GeoPoint> {
        val edgePoints = ArrayList<GeoPoint>()
        for (shape in shapes) {
            edgePoints.addAll(shape.getEdgePoints())
        }
        return edgePoints.toTypedArray()
    }

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean {
        for (shape in shapes) {
            if (shape.intersects(plane, notablePoints, *bounds)) {
                return true
            }
        }
        return false
    }

    override fun getBounds(bounds: Bounds) {
        for (shape in shapes) {
            shape.getBounds(bounds)
        }
    }

    /** Return a read-only view of the composed member shapes. */
    public fun getShapes(): List<T> = shapes.toList()

    override fun write(output: DataOutput) {
        SerializableObject.writeHeterogeneousArray(output, shapes)
    }

    override fun hashCode(): Int = super.hashCode() + shapes.hashCode()

    override fun equals(other: Any?): Boolean {
        if (other !is GeoBaseCompositeShape<*>) return false
        return super.equals(other) && shapes == other.shapes
    }
}

/**
 * Base class for composite [GeoMembershipShape] containers.
 */
public abstract class GeoBaseCompositeMembershipShape<T : GeoMembershipShape>(
    planetModel: PlanetModel,
) : GeoBaseCompositeShape<T>(planetModel), GeoMembershipShape {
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
        var distance = Double.POSITIVE_INFINITY
        for (shape in shapes) {
            val d = shape.computeOutsideDistance(distanceStyle, x, y, z)
            if (d < distance) {
                distance = d
            }
        }
        return distance
    }
}

/**
 * Base class for composite [GeoAreaShape] containers implementing edge intersection and
 * [getRelationship].
 */
public abstract class GeoBaseCompositeAreaShape<T : GeoAreaShape>(
    planetModel: PlanetModel,
) : GeoBaseCompositeMembershipShape<T>(planetModel), GeoAreaShape {
    override fun intersects(geoShape: GeoShape): Boolean {
        for (geoAreaShape in shapes) {
            if (geoAreaShape.intersects(geoShape)) {
                return true
            }
        }
        return false
    }

    override fun getRelationship(shape: GeoShape): Int {
        require(shape.getPlanetModel() == planetModel) {
            "Cannot relate shapes with different planet models."
        }
        val insideGeoAreaShape = isShapeInsideGeoAreaShape(shape)
        if (insideGeoAreaShape == SOME_INSIDE) return GeoArea.OVERLAPS

        val insideShape = isGeoAreaShapeInsideShape(shape)
        if (insideShape == SOME_INSIDE) return GeoArea.OVERLAPS

        if (insideGeoAreaShape == ALL_INSIDE && insideShape == ALL_INSIDE) return GeoArea.OVERLAPS

        if (intersects(shape)) return GeoArea.OVERLAPS

        if (insideGeoAreaShape == ALL_INSIDE) return GeoArea.WITHIN

        if (insideShape == ALL_INSIDE) return GeoArea.CONTAINS

        return GeoArea.DISJOINT
    }

    /** Determine whether all, some, or none of [geoShape]'s edge points lie inside this shape. */
    protected fun isShapeInsideGeoAreaShape(geoShape: GeoShape): Int {
        var foundOutside = false
        var foundInside = false
        for (p in geoShape.getEdgePoints()) {
            if (isWithin(p)) {
                foundInside = true
            } else {
                foundOutside = true
            }
            if (foundInside && foundOutside) return SOME_INSIDE
        }
        if (!foundInside && !foundOutside) return NONE_INSIDE
        if (foundInside && !foundOutside) return ALL_INSIDE
        return NONE_INSIDE
    }

    /** Determine whether all, some, or none of this shape's edge points lie inside [geoShape]. */
    protected fun isGeoAreaShapeInsideShape(geoShape: GeoShape): Int {
        var foundOutside = false
        var foundInside = false
        for (p in getEdgePoints()) {
            if (geoShape.isWithin(p)) {
                foundInside = true
            } else {
                foundOutside = true
            }
            if (foundInside && foundOutside) return SOME_INSIDE
        }
        if (!foundInside && !foundOutside) return NONE_INSIDE
        if (foundInside && !foundOutside) return ALL_INSIDE
        return NONE_INSIDE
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
 * Composite [GeoMembershipShape] uniting an arbitrary set of [GeoMembershipShape] components.
 */
public open class GeoCompositeMembershipShape(
    planetModel: PlanetModel,
) : GeoBaseCompositeMembershipShape<GeoMembershipShape>(planetModel) {
    override fun equals(other: Any?): Boolean {
        if (other !is GeoCompositeMembershipShape) return false
        return super.equals(other)
    }

    override fun hashCode(): Int = super.hashCode()

    override fun toString(): String = "GeoCompositeMembershipShape: {$shapes}"
}

/**
 * Composite [GeoAreaShape] uniting an arbitrary set of [GeoAreaShape] components.
 */
public open class GeoCompositeAreaShape(
    planetModel: PlanetModel,
) : GeoBaseCompositeAreaShape<GeoAreaShape>(planetModel) {
    override fun equals(other: Any?): Boolean {
        if (other !is GeoCompositeAreaShape) return false
        return super.equals(other)
    }

    override fun hashCode(): Int = super.hashCode()

    override fun toString(): String = "GeoCompositeAreaShape: {$shapes}"
}
