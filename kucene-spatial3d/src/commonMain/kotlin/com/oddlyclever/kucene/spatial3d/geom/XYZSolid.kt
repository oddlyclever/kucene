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
import kotlin.math.abs

/**
 * Interface for Cartesian XYZ bounding solids defining a [GeoArea] on a planet surface.
 */
public interface XYZSolid : GeoArea, PlanetObject

/**
 * Shared base class for XYZ solid area shapes.
 */
public abstract class BaseXYZSolid(planetModel: PlanetModel) : BasePlanetObject(planetModel), XYZSolid {
    override fun isWithin(point: Vector): Boolean = isWithin(point.x, point.y, point.z)

    abstract override fun isWithin(x: Double, y: Double, z: Double): Boolean

    /**
     * Determine the relationship between this area and [path]'s edge points.
     */
    protected fun isShapeInsideArea(path: GeoShape): Int {
        val pathPoints = path.getEdgePoints()
        if (pathPoints.isEmpty()) {
            return NO_EDGEPOINTS
        }
        var foundOutside = false
        var foundInside = false
        for (p in pathPoints) {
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
     * Determine the relationship between this area's edge points and [path].
     */
    protected fun isAreaInsideShape(path: GeoShape): Int {
        val edgePoints = getEdgePoints()
        if (edgePoints.isEmpty()) {
            return NO_EDGEPOINTS
        }
        var foundOutside = false
        var foundInside = false
        for (p in edgePoints) {
            if (path.isWithin(p)) {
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

    /** Return edge points lying on the planet surface for this solid. */
    protected abstract fun getEdgePoints(): Array<GeoPoint>

    /**
     * Shared [getRelationship] skeleton taking an edge-intersection predicate.
     */
    protected fun computeRelationship(
        path: GeoShape,
        intersectsEdges: () -> Boolean,
    ): Int {
        val insideRectangle = isShapeInsideArea(path)
        if (insideRectangle == SOME_INSIDE) return GeoArea.OVERLAPS
        val insideShape = isAreaInsideShape(path)
        if (insideShape == SOME_INSIDE) return GeoArea.OVERLAPS
        if (insideRectangle == ALL_INSIDE && insideShape == ALL_INSIDE) return GeoArea.OVERLAPS
        if (intersectsEdges()) return GeoArea.OVERLAPS
        if (insideRectangle == ALL_INSIDE) return GeoArea.WITHIN
        if (insideShape == ALL_INSIDE) return GeoArea.CONTAINS
        return GeoArea.DISJOINT
    }

    override fun equals(other: Any?): Boolean {
        if (other !is BaseXYZSolid) return false
        return super.equals(other)
    }

    override fun hashCode(): Int = super.hashCode()

    public companion object {
        @JvmField internal val xUnitVector: Vector = Vector(1.0, 0.0, 0.0)
        @JvmField internal val yUnitVector: Vector = Vector(0.0, 1.0, 0.0)
        @JvmField internal val zUnitVector: Vector = Vector(0.0, 0.0, 1.0)
        @JvmField internal val xVerticalPlane: Plane = Plane(0.0, 1.0, 0.0, 0.0)
        @JvmField internal val yVerticalPlane: Plane = Plane(1.0, 0.0, 0.0, 0.0)
        @JvmField internal val EMPTY_POINTS: Array<GeoPoint> = emptyArray()

        internal const val ALL_INSIDE: Int = 0
        internal const val SOME_INSIDE: Int = 1
        internal const val NONE_INSIDE: Int = 2
        internal const val NO_EDGEPOINTS: Int = 3

        /** Concatenate multiple [GeoPoint] arrays into one array. */
        internal fun glueTogether(vararg pointArrays: Array<GeoPoint>): Array<GeoPoint> {
            var count = 0
            for (pointArray in pointArrays) {
                count += pointArray.size
            }
            val rval = ArrayList<GeoPoint>(count)
            for (pointArray in pointArrays) {
                for (point in pointArray) {
                    rval.add(point)
                }
            }
            return rval.toTypedArray()
        }

        internal fun sampleSinglePlaneEdges(
            planetModel: PlanetModel,
            plane: Plane,
            perpPlane: Plane,
            inWorldRange: Boolean,
            crossesOriginAxes: Boolean,
            allFourCornersOutside: Boolean,
        ): Array<GeoPoint> {
            if (inWorldRange && crossesOriginAxes && allFourCornersOutside) {
                val intPoint = plane.getSampleIntersectionPoint(planetModel, perpPlane)
                if (intPoint != null) {
                    return arrayOf(intPoint)
                }
            }
            return EMPTY_POINTS
        }
    }
}

/**
 * Factory for creating [XYZSolid] instances given `(minX..maxX, minY..maxY, minZ..maxZ)` bounds.
 */
public object XYZSolidFactory {
    /**
     * Create an [XYZSolid] matching the specified X/Y/Z extents on [planetModel], selecting a
     * degenerate plane, line, or point specialization when bounds collapse along one or more axes.
     */
    public fun makeXYZSolid(
        planetModel: PlanetModel,
        minX: Double,
        maxX: Double,
        minY: Double,
        maxY: Double,
        minZ: Double,
        maxZ: Double,
    ): XYZSolid {
        if (abs(maxX - minX) < Vector.MINIMUM_RESOLUTION) {
            if (abs(maxY - minY) < Vector.MINIMUM_RESOLUTION) {
                return if (abs(maxZ - minZ) < Vector.MINIMUM_RESOLUTION) {
                    dXdYdZSolid(planetModel, (minX + maxX) * 0.5, (minY + maxY) * 0.5, minZ)
                } else {
                    dXdYZSolid(planetModel, (minX + maxX) * 0.5, (minY + maxY) * 0.5, minZ, maxZ)
                }
            } else {
                return if (abs(maxZ - minZ) < Vector.MINIMUM_RESOLUTION) {
                    dXYdZSolid(planetModel, (minX + maxX) * 0.5, minY, maxY, (minZ + maxZ) * 0.5)
                } else {
                    dXYZSolid(planetModel, (minX + maxX) * 0.5, minY, maxY, minZ, maxZ)
                }
            }
        }
        if (abs(maxY - minY) < Vector.MINIMUM_RESOLUTION) {
            return if (abs(maxZ - minZ) < Vector.MINIMUM_RESOLUTION) {
                XdYdZSolid(planetModel, minX, maxX, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5)
            } else {
                XdYZSolid(planetModel, minX, maxX, (minY + maxY) * 0.5, minZ, maxZ)
            }
        }
        if (abs(maxZ - minZ) < Vector.MINIMUM_RESOLUTION) {
            return XYdZSolid(planetModel, minX, maxX, minY, maxY, (minZ + maxZ) * 0.5)
        }
        return StandardXYZSolid(planetModel, minX, maxX, minY, maxY, minZ, maxZ)
    }

    /** Create an [XYZSolid] from an [XYZBounds] container on [planetModel]. */
    public fun makeXYZSolid(planetModel: PlanetModel, bounds: XYZBounds): XYZSolid = makeXYZSolid(
        planetModel,
        bounds.getMinimumX() ?: throw IllegalArgumentException("Missing minX bound"),
        bounds.getMaximumX() ?: throw IllegalArgumentException("Missing maxX bound"),
        bounds.getMinimumY() ?: throw IllegalArgumentException("Missing minY bound"),
        bounds.getMaximumY() ?: throw IllegalArgumentException("Missing maxY bound"),
        bounds.getMinimumZ() ?: throw IllegalArgumentException("Missing minZ bound"),
        bounds.getMaximumZ() ?: throw IllegalArgumentException("Missing maxZ bound"),
    )
}

/**
 * Non-degenerate 3D box bounded by six axis-aligned planes `(minX, maxX, minY, maxY, minZ, maxZ)`.
 */
internal class StandardXYZSolid(
    planetModel: PlanetModel,
    private val minX: Double,
    private val maxX: Double,
    private val minY: Double,
    private val maxY: Double,
    private val minZ: Double,
    private val maxZ: Double,
) : BaseXYZSolid(planetModel) {
    private val isWholeWorld: Boolean
    private val minXPlane: SidedPlane?
    private val maxXPlane: SidedPlane?
    private val minYPlane: SidedPlane?
    private val maxYPlane: SidedPlane?
    private val minZPlane: SidedPlane?
    private val maxZPlane: SidedPlane?

    private val minXPlaneIntersects: Boolean
    private val maxXPlaneIntersects: Boolean
    private val minYPlaneIntersects: Boolean
    private val maxYPlaneIntersects: Boolean
    private val minZPlaneIntersects: Boolean
    private val maxZPlaneIntersects: Boolean

    private val edgePoints: Array<GeoPoint>
    private val notableMinXPoints: Array<GeoPoint>
    private val notableMaxXPoints: Array<GeoPoint>
    private val notableMinYPoints: Array<GeoPoint>
    private val notableMaxYPoints: Array<GeoPoint>
    private val notableMinZPoints: Array<GeoPoint>
    private val notableMaxZPoints: Array<GeoPoint>

    init {
        if (maxX - minX < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("X values in wrong order or identical")
        }
        if (maxY - minY < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("Y values in wrong order or identical")
        }
        if (maxZ - minZ < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("Z values in wrong order or identical")
        }

        val worldMinX = planetModel.getMinimumXValue()
        val worldMaxX = planetModel.getMaximumXValue()
        val worldMinY = planetModel.getMinimumYValue()
        val worldMaxY = planetModel.getMaximumYValue()
        val worldMinZ = planetModel.getMinimumZValue()
        val worldMaxZ = planetModel.getMaximumZValue()

        isWholeWorld =
            (minX - worldMinX < -Vector.MINIMUM_RESOLUTION) &&
                (maxX - worldMaxX > Vector.MINIMUM_RESOLUTION) &&
                (minY - worldMinY < -Vector.MINIMUM_RESOLUTION) &&
                (maxY - worldMaxY > Vector.MINIMUM_RESOLUTION) &&
                (minZ - worldMinZ < -Vector.MINIMUM_RESOLUTION) &&
                (maxZ - worldMaxZ > Vector.MINIMUM_RESOLUTION)

        if (isWholeWorld) {
            minXPlane = null
            maxXPlane = null
            minYPlane = null
            maxYPlane = null
            minZPlane = null
            maxZPlane = null
            minXPlaneIntersects = false
            maxXPlaneIntersects = false
            minYPlaneIntersects = false
            maxYPlaneIntersects = false
            minZPlaneIntersects = false
            maxZPlaneIntersects = false
            notableMinXPoints = EMPTY_POINTS
            notableMaxXPoints = EMPTY_POINTS
            notableMinYPoints = EMPTY_POINTS
            notableMaxYPoints = EMPTY_POINTS
            notableMinZPoints = EMPTY_POINTS
            notableMaxZPoints = EMPTY_POINTS
            edgePoints = EMPTY_POINTS
        } else {
            val minXP = SidedPlane(maxX, 0.0, 0.0, xUnitVector, -minX)
            val maxXP = SidedPlane(minX, 0.0, 0.0, xUnitVector, -maxX)
            val minYP = SidedPlane(0.0, maxY, 0.0, yUnitVector, -minY)
            val maxYP = SidedPlane(0.0, minY, 0.0, yUnitVector, -maxY)
            val minZP = SidedPlane(0.0, 0.0, maxZ, zUnitVector, -minZ)
            val maxZP = SidedPlane(0.0, 0.0, minZ, zUnitVector, -maxZ)
            minXPlane = minXP
            maxXPlane = maxXP
            minYPlane = minYP
            maxYPlane = maxYP
            minZPlane = minZP
            maxZPlane = maxZP

            val minXminY = minXP.findIntersections(planetModel, minYP, maxXP, maxYP, minZP, maxZP) ?: EMPTY_POINTS
            val minXmaxY = minXP.findIntersections(planetModel, maxYP, maxXP, minYP, minZP, maxZP) ?: EMPTY_POINTS
            val minXminZ = minXP.findIntersections(planetModel, minZP, maxXP, maxZP, minYP, maxYP) ?: EMPTY_POINTS
            val minXmaxZ = minXP.findIntersections(planetModel, maxZP, maxXP, minZP, minYP, maxYP) ?: EMPTY_POINTS

            val maxXminY = maxXP.findIntersections(planetModel, minYP, minXP, maxYP, minZP, maxZP) ?: EMPTY_POINTS
            val maxXmaxY = maxXP.findIntersections(planetModel, maxYP, minXP, minYP, minZP, maxZP) ?: EMPTY_POINTS
            val maxXminZ = maxXP.findIntersections(planetModel, minZP, minXP, maxZP, minYP, maxYP) ?: EMPTY_POINTS
            val maxXmaxZ = maxXP.findIntersections(planetModel, maxZP, minXP, minZP, minYP, maxYP) ?: EMPTY_POINTS

            val minYminZ = minYP.findIntersections(planetModel, minZP, maxYP, maxZP, minXP, maxXP) ?: EMPTY_POINTS
            val minYmaxZ = minYP.findIntersections(planetModel, maxZP, maxYP, minZP, minXP, maxXP) ?: EMPTY_POINTS
            val maxYminZ = maxYP.findIntersections(planetModel, minZP, minYP, maxZP, minXP, maxXP) ?: EMPTY_POINTS
            val maxYmaxZ = maxYP.findIntersections(planetModel, maxZP, minYP, minZP, minXP, maxXP) ?: EMPTY_POINTS

            notableMinXPoints = glueTogether(minXminY, minXmaxY, minXminZ, minXmaxZ)
            notableMaxXPoints = glueTogether(maxXminY, maxXmaxY, maxXminZ, maxXmaxZ)
            notableMinYPoints = glueTogether(minXminY, maxXminY, minYminZ, minYmaxZ)
            notableMaxYPoints = glueTogether(minXmaxY, maxXmaxY, maxYminZ, maxYmaxZ)
            notableMinZPoints = glueTogether(minXminZ, maxXminZ, minYminZ, maxYminZ)
            notableMaxZPoints = glueTogether(minXmaxZ, maxXmaxZ, minYmaxZ, maxYmaxZ)

            val minXminYminZ = planetModel.pointOutside(minX, minY, minZ)
            val minXminYmaxZ = planetModel.pointOutside(minX, minY, maxZ)
            val minXmaxYminZ = planetModel.pointOutside(minX, maxY, minZ)
            val minXmaxYmaxZ = planetModel.pointOutside(minX, maxY, maxZ)
            val maxXminYminZ = planetModel.pointOutside(maxX, minY, minZ)
            val maxXminYmaxZ = planetModel.pointOutside(maxX, minY, maxZ)
            val maxXmaxYminZ = planetModel.pointOutside(maxX, maxY, minZ)
            val maxXmaxYmaxZ = planetModel.pointOutside(maxX, maxY, maxZ)

            val minXEdges = sampleSinglePlaneEdges(
                planetModel, minXP, xVerticalPlane,
                minX - worldMinX >= -Vector.MINIMUM_RESOLUTION && minX - worldMaxX <= Vector.MINIMUM_RESOLUTION,
                minY < 0.0 && maxY > 0.0 && minZ < 0.0 && maxZ > 0.0,
                minXminYminZ && minXminYmaxZ && minXmaxYminZ && minXmaxYmaxZ,
            )
            val maxXEdges = sampleSinglePlaneEdges(
                planetModel, maxXP, xVerticalPlane,
                maxX - worldMinX >= -Vector.MINIMUM_RESOLUTION && maxX - worldMaxX <= Vector.MINIMUM_RESOLUTION,
                minY < 0.0 && maxY > 0.0 && minZ < 0.0 && maxZ > 0.0,
                maxXminYminZ && maxXminYmaxZ && maxXmaxYminZ && maxXmaxYmaxZ,
            )
            val minYEdges = sampleSinglePlaneEdges(
                planetModel, minYP, yVerticalPlane,
                minY - worldMinY >= -Vector.MINIMUM_RESOLUTION && minY - worldMaxY <= Vector.MINIMUM_RESOLUTION,
                minX < 0.0 && maxX > 0.0 && minZ < 0.0 && maxZ > 0.0,
                minXminYminZ && minXminYmaxZ && maxXminYminZ && maxXminYmaxZ,
            )
            val maxYEdges = sampleSinglePlaneEdges(
                planetModel, maxYP, yVerticalPlane,
                maxY - worldMinY >= -Vector.MINIMUM_RESOLUTION && maxY - worldMaxY <= Vector.MINIMUM_RESOLUTION,
                minX < 0.0 && maxX > 0.0 && minZ < 0.0 && maxZ > 0.0,
                minXmaxYminZ && minXmaxYmaxZ && maxXmaxYminZ && maxXmaxYmaxZ,
            )
            val minZEdges = sampleSinglePlaneEdges(
                planetModel, minZP, xVerticalPlane,
                minZ - worldMinZ >= -Vector.MINIMUM_RESOLUTION && minZ - worldMaxZ <= Vector.MINIMUM_RESOLUTION,
                minX < 0.0 && maxX > 0.0 && minY < 0.0 && maxY > 0.0,
                minXminYminZ && minXmaxYminZ && maxXminYminZ && maxXmaxYminZ,
            )
            val maxZEdges = sampleSinglePlaneEdges(
                planetModel, maxZP, xVerticalPlane,
                maxZ - worldMinZ >= -Vector.MINIMUM_RESOLUTION && maxZ - worldMaxZ <= Vector.MINIMUM_RESOLUTION,
                minX < 0.0 && maxX > 0.0 && minY < 0.0 && maxY > 0.0,
                minXminYmaxZ && minXmaxYmaxZ && maxXminYmaxZ && maxXmaxYmaxZ,
            )

            minXPlaneIntersects = notableMinXPoints.isNotEmpty() || minXEdges.isNotEmpty()
            maxXPlaneIntersects = notableMaxXPoints.isNotEmpty() || maxXEdges.isNotEmpty()
            minYPlaneIntersects = notableMinYPoints.isNotEmpty() || minYEdges.isNotEmpty()
            maxYPlaneIntersects = notableMaxYPoints.isNotEmpty() || maxYEdges.isNotEmpty()
            minZPlaneIntersects = notableMinZPoints.isNotEmpty() || minZEdges.isNotEmpty()
            maxZPlaneIntersects = notableMaxZPoints.isNotEmpty() || maxZEdges.isNotEmpty()

            edgePoints = glueTogether(
                minXminY, minXmaxY, minXminZ, minXmaxZ,
                maxXminY, maxXmaxY, maxXminZ, maxXmaxZ,
                minYminZ, minYmaxZ, maxYminZ, maxYmaxZ,
                minXEdges, maxXEdges, minYEdges, maxYEdges, minZEdges, maxZEdges,
            )
        }
    }

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun isWithin(x: Double, y: Double, z: Double): Boolean {
        if (isWholeWorld) return true
        return minXPlane!!.isWithin(x, y, z) &&
            maxXPlane!!.isWithin(x, y, z) &&
            minYPlane!!.isWithin(x, y, z) &&
            maxYPlane!!.isWithin(x, y, z) &&
            minZPlane!!.isWithin(x, y, z) &&
            maxZPlane!!.isWithin(x, y, z)
    }

    override fun getRelationship(shape: GeoShape): Int {
        if (isWholeWorld) {
            return if (shape.getEdgePoints().isNotEmpty()) GeoArea.WITHIN else GeoArea.OVERLAPS
        }
        return computeRelationship(shape) {
            (minXPlaneIntersects && shape.intersects(minXPlane!!, notableMinXPoints, maxXPlane!!, minYPlane!!, maxYPlane!!, minZPlane!!, maxZPlane!!)) ||
                (maxXPlaneIntersects && shape.intersects(maxXPlane!!, notableMaxXPoints, minXPlane!!, minYPlane!!, maxYPlane!!, minZPlane!!, maxZPlane!!)) ||
                (minYPlaneIntersects && shape.intersects(minYPlane!!, notableMinYPoints, maxYPlane!!, minXPlane!!, maxXPlane!!, minZPlane!!, maxZPlane!!)) ||
                (maxYPlaneIntersects && shape.intersects(maxYPlane!!, notableMaxYPoints, minYPlane!!, minXPlane!!, maxXPlane!!, minZPlane!!, maxZPlane!!)) ||
                (minZPlaneIntersects && shape.intersects(minZPlane!!, notableMinZPoints, maxZPlane!!, minXPlane!!, maxXPlane!!, minYPlane!!, maxYPlane!!)) ||
                (maxZPlaneIntersects && shape.intersects(maxZPlane!!, notableMaxZPoints, minZPlane!!, minXPlane!!, maxXPlane!!, minYPlane!!, maxYPlane!!))
        }
    }

    override fun equals(other: Any?): Boolean {
        if (other !is StandardXYZSolid) return false
        if (!super.equals(other) || other.isWholeWorld != isWholeWorld) return false
        if (!isWholeWorld) {
            return other.minXPlane == minXPlane &&
                other.maxXPlane == maxXPlane &&
                other.minYPlane == minYPlane &&
                other.maxYPlane == maxYPlane &&
                other.minZPlane == minZPlane &&
                other.maxZPlane == maxZPlane
        }
        return true
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + (if (isWholeWorld) 1 else 0)
        if (!isWholeWorld) {
            result = 31 * result + minXPlane.hashCode()
            result = 31 * result + maxXPlane.hashCode()
            result = 31 * result + minYPlane.hashCode()
            result = 31 * result + maxYPlane.hashCode()
            result = 31 * result + minZPlane.hashCode()
            result = 31 * result + maxZPlane.hashCode()
        }
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, minX)
        SerializableObject.writeDouble(output, maxX)
        SerializableObject.writeDouble(output, minY)
        SerializableObject.writeDouble(output, maxY)
        SerializableObject.writeDouble(output, minZ)
        SerializableObject.writeDouble(output, maxZ)
    }

    override fun toString(): String =
        "StandardXYZSolid: {planetmodel=$planetModel, isWholeWorld=$isWholeWorld, " +
            "minXplane=$minXPlane, maxXplane=$maxXPlane, minYplane=$minYPlane, " +
            "maxYplane=$maxYPlane, minZplane=$minZPlane, maxZplane=$maxZPlane}"
}

/** Degenerate in X: bounded rectangle on plane `x = X`. */
internal class dXYZSolid(
    planetModel: PlanetModel,
    private val xVal: Double,
    private val minY: Double,
    private val maxY: Double,
    private val minZ: Double,
    private val maxZ: Double,
) : BaseXYZSolid(planetModel) {
    private val xPlane: Plane
    private val minYPlane: SidedPlane
    private val maxYPlane: SidedPlane
    private val minZPlane: SidedPlane
    private val maxZPlane: SidedPlane
    private val edgePoints: Array<GeoPoint>
    private val notableXPoints: Array<GeoPoint>

    init {
        if (maxY - minY < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("Y values in wrong order or identical")
        }
        if (maxZ - minZ < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("Z values in wrong order or identical")
        }
        xPlane = Plane(xUnitVector, -xVal)
        minYPlane = SidedPlane(0.0, maxY, 0.0, yUnitVector, -minY)
        maxYPlane = SidedPlane(0.0, minY, 0.0, yUnitVector, -maxY)
        minZPlane = SidedPlane(0.0, 0.0, maxZ, zUnitVector, -minZ)
        maxZPlane = SidedPlane(0.0, 0.0, minZ, zUnitVector, -maxZ)

        val xMinY = xPlane.findIntersections(planetModel, minYPlane, maxYPlane, minZPlane, maxZPlane) ?: EMPTY_POINTS
        val xMaxY = xPlane.findIntersections(planetModel, maxYPlane, minYPlane, minZPlane, maxZPlane) ?: EMPTY_POINTS
        val xMinZ = xPlane.findIntersections(planetModel, minZPlane, maxZPlane, minYPlane, maxYPlane) ?: EMPTY_POINTS
        val xMaxZ = xPlane.findIntersections(planetModel, maxZPlane, minZPlane, minYPlane, maxYPlane) ?: EMPTY_POINTS
        notableXPoints = glueTogether(xMinY, xMaxY, xMinZ, xMaxZ)

        val xEdges = sampleSinglePlaneEdges(
            planetModel, xPlane, xVerticalPlane,
            xVal - planetModel.getMinimumXValue() >= -Vector.MINIMUM_RESOLUTION &&
                xVal - planetModel.getMaximumXValue() <= Vector.MINIMUM_RESOLUTION,
            minY < 0.0 && maxY > 0.0 && minZ < 0.0 && maxZ > 0.0,
            planetModel.pointOutside(xVal, minY, minZ) &&
                planetModel.pointOutside(xVal, minY, maxZ) &&
                planetModel.pointOutside(xVal, maxY, minZ) &&
                planetModel.pointOutside(xVal, maxY, maxZ),
        )
        edgePoints = glueTogether(xMinY, xMaxY, xMinZ, xMaxZ, xEdges)
    }

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        xPlane.evaluateIsZero(x, y, z) &&
            minYPlane.isWithin(x, y, z) &&
            maxYPlane.isWithin(x, y, z) &&
            minZPlane.isWithin(x, y, z) &&
            maxZPlane.isWithin(x, y, z)

    override fun getRelationship(shape: GeoShape): Int = computeRelationship(shape) {
        shape.intersects(xPlane, notableXPoints, minYPlane, maxYPlane, minZPlane, maxZPlane)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is dXYZSolid) return false
        return super.equals(other) &&
            other.xPlane == xPlane &&
            other.minYPlane == minYPlane &&
            other.maxYPlane == maxYPlane &&
            other.minZPlane == minZPlane &&
            other.maxZPlane == maxZPlane
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + xPlane.hashCode()
        result = 31 * result + minYPlane.hashCode()
        result = 31 * result + maxYPlane.hashCode()
        result = 31 * result + minZPlane.hashCode()
        result = 31 * result + maxZPlane.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, xVal)
        SerializableObject.writeDouble(output, minY)
        SerializableObject.writeDouble(output, maxY)
        SerializableObject.writeDouble(output, minZ)
        SerializableObject.writeDouble(output, maxZ)
    }

    override fun toString(): String =
        "dXYZSolid: {planetmodel=$planetModel, xplane=$xPlane, minYplane=$minYPlane, " +
            "maxYplane=$maxYPlane, minZplane=$minZPlane, maxZplane=$maxZPlane}"
}

/** Degenerate in Y: bounded rectangle on plane `y = Y`. */
internal class XdYZSolid(
    planetModel: PlanetModel,
    private val minX: Double,
    private val maxX: Double,
    private val yVal: Double,
    private val minZ: Double,
    private val maxZ: Double,
) : BaseXYZSolid(planetModel) {
    private val minXPlane: SidedPlane
    private val maxXPlane: SidedPlane
    private val yPlane: Plane
    private val minZPlane: SidedPlane
    private val maxZPlane: SidedPlane
    private val edgePoints: Array<GeoPoint>
    private val notableYPoints: Array<GeoPoint>

    init {
        if (maxX - minX < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("X values in wrong order or identical")
        }
        if (maxZ - minZ < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("Z values in wrong order or identical")
        }
        minXPlane = SidedPlane(maxX, 0.0, 0.0, xUnitVector, -minX)
        maxXPlane = SidedPlane(minX, 0.0, 0.0, xUnitVector, -maxX)
        yPlane = Plane(yUnitVector, -yVal)
        minZPlane = SidedPlane(0.0, 0.0, maxZ, zUnitVector, -minZ)
        maxZPlane = SidedPlane(0.0, 0.0, minZ, zUnitVector, -maxZ)

        val minXY = minXPlane.findIntersections(planetModel, yPlane, maxXPlane, minZPlane, maxZPlane) ?: EMPTY_POINTS
        val maxXY = maxXPlane.findIntersections(planetModel, yPlane, minXPlane, minZPlane, maxZPlane) ?: EMPTY_POINTS
        val yMinZ = yPlane.findIntersections(planetModel, minZPlane, maxZPlane, minXPlane, maxXPlane) ?: EMPTY_POINTS
        val yMaxZ = yPlane.findIntersections(planetModel, maxZPlane, minZPlane, minXPlane, maxXPlane) ?: EMPTY_POINTS
        notableYPoints = glueTogether(minXY, maxXY, yMinZ, yMaxZ)

        val yEdges = sampleSinglePlaneEdges(
            planetModel, yPlane, yVerticalPlane,
            yVal - planetModel.getMinimumYValue() >= -Vector.MINIMUM_RESOLUTION &&
                yVal - planetModel.getMaximumYValue() <= Vector.MINIMUM_RESOLUTION,
            minX < 0.0 && maxX > 0.0 && minZ < 0.0 && maxZ > 0.0,
            planetModel.pointOutside(minX, yVal, minZ) &&
                planetModel.pointOutside(minX, yVal, maxZ) &&
                planetModel.pointOutside(maxX, yVal, minZ) &&
                planetModel.pointOutside(maxX, yVal, maxZ),
        )
        edgePoints = glueTogether(minXY, maxXY, yMinZ, yMaxZ, yEdges)
    }

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        minXPlane.isWithin(x, y, z) &&
            maxXPlane.isWithin(x, y, z) &&
            yPlane.evaluateIsZero(x, y, z) &&
            minZPlane.isWithin(x, y, z) &&
            maxZPlane.isWithin(x, y, z)

    override fun getRelationship(shape: GeoShape): Int = computeRelationship(shape) {
        shape.intersects(yPlane, notableYPoints, minXPlane, maxXPlane, minZPlane, maxZPlane)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is XdYZSolid) return false
        return super.equals(other) &&
            other.minXPlane == minXPlane &&
            other.maxXPlane == maxXPlane &&
            other.yPlane == yPlane &&
            other.minZPlane == minZPlane &&
            other.maxZPlane == maxZPlane
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + minXPlane.hashCode()
        result = 31 * result + maxXPlane.hashCode()
        result = 31 * result + yPlane.hashCode()
        result = 31 * result + minZPlane.hashCode()
        result = 31 * result + maxZPlane.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, minX)
        SerializableObject.writeDouble(output, maxX)
        SerializableObject.writeDouble(output, yVal)
        SerializableObject.writeDouble(output, minZ)
        SerializableObject.writeDouble(output, maxZ)
    }

    override fun toString(): String =
        "XdYZSolid: {planetmodel=$planetModel, minXplane=$minXPlane, maxXplane=$maxXPlane, " +
            "yplane=$yPlane, minZplane=$minZPlane, maxZplane=$maxZPlane}"
}

/** Degenerate in Z: bounded rectangle on plane `z = Z`. */
internal class XYdZSolid(
    planetModel: PlanetModel,
    private val minX: Double,
    private val maxX: Double,
    private val minY: Double,
    private val maxY: Double,
    private val zVal: Double,
) : BaseXYZSolid(planetModel) {
    private val minXPlane: SidedPlane
    private val maxXPlane: SidedPlane
    private val minYPlane: SidedPlane
    private val maxYPlane: SidedPlane
    private val zPlane: Plane
    private val edgePoints: Array<GeoPoint>
    private val notableZPoints: Array<GeoPoint>

    init {
        if (maxX - minX < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("X values in wrong order or identical")
        }
        if (maxY - minY < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("Y values in wrong order or identical")
        }
        minXPlane = SidedPlane(maxX, 0.0, 0.0, xUnitVector, -minX)
        maxXPlane = SidedPlane(minX, 0.0, 0.0, xUnitVector, -maxX)
        minYPlane = SidedPlane(0.0, maxY, 0.0, yUnitVector, -minY)
        maxYPlane = SidedPlane(0.0, minY, 0.0, yUnitVector, -maxY)
        zPlane = Plane(zUnitVector, -zVal)

        val minXZ = minXPlane.findIntersections(planetModel, zPlane, maxXPlane, minYPlane, maxYPlane) ?: EMPTY_POINTS
        val maxXZ = maxXPlane.findIntersections(planetModel, zPlane, minXPlane, minYPlane, maxYPlane) ?: EMPTY_POINTS
        val minYZ = minYPlane.findIntersections(planetModel, zPlane, maxYPlane, minXPlane, maxXPlane) ?: EMPTY_POINTS
        val maxYZ = maxYPlane.findIntersections(planetModel, zPlane, minYPlane, minXPlane, maxXPlane) ?: EMPTY_POINTS
        notableZPoints = glueTogether(minXZ, maxXZ, minYZ, maxYZ)

        val zEdges = sampleSinglePlaneEdges(
            planetModel, zPlane, xVerticalPlane,
            zVal - planetModel.getMinimumZValue() >= -Vector.MINIMUM_RESOLUTION &&
                zVal - planetModel.getMaximumZValue() <= Vector.MINIMUM_RESOLUTION,
            minX < 0.0 && maxX > 0.0 && minY < 0.0 && maxY > 0.0,
            planetModel.pointOutside(minX, minY, zVal) &&
                planetModel.pointOutside(minX, maxY, zVal) &&
                planetModel.pointOutside(maxX, minY, zVal) &&
                planetModel.pointOutside(maxX, maxY, zVal),
        )
        edgePoints = glueTogether(minXZ, maxXZ, minYZ, maxYZ, zEdges)
    }

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        minXPlane.isWithin(x, y, z) &&
            maxXPlane.isWithin(x, y, z) &&
            minYPlane.isWithin(x, y, z) &&
            maxYPlane.isWithin(x, y, z) &&
            zPlane.evaluateIsZero(x, y, z)

    override fun getRelationship(shape: GeoShape): Int = computeRelationship(shape) {
        shape.intersects(zPlane, notableZPoints, minXPlane, maxXPlane, minYPlane, maxYPlane)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is XYdZSolid) return false
        return super.equals(other) &&
            other.minXPlane == minXPlane &&
            other.maxXPlane == maxXPlane &&
            other.minYPlane == minYPlane &&
            other.maxYPlane == maxYPlane &&
            other.zPlane == zPlane
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + minXPlane.hashCode()
        result = 31 * result + maxXPlane.hashCode()
        result = 31 * result + minYPlane.hashCode()
        result = 31 * result + maxYPlane.hashCode()
        result = 31 * result + zPlane.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, minX)
        SerializableObject.writeDouble(output, maxX)
        SerializableObject.writeDouble(output, minY)
        SerializableObject.writeDouble(output, maxY)
        SerializableObject.writeDouble(output, zVal)
    }

    override fun toString(): String =
        "XYdZSolid: {planetmodel=$planetModel, minXplane=$minXPlane, maxXplane=$maxXPlane, " +
            "minYplane=$minYPlane, maxYplane=$maxYPlane, zplane=$zPlane}"
}

/** Shared base for 2-axis-degenerate line solids holding 0..2 surface points. */
internal abstract class PointSetXYZSolid(
    planetModel: PlanetModel,
    protected val surfacePoints: Array<GeoPoint>,
    private val typeName: String,
) : BaseXYZSolid(planetModel) {
    override fun getEdgePoints(): Array<GeoPoint> = surfacePoints

    override fun isWithin(x: Double, y: Double, z: Double): Boolean {
        for (p in surfacePoints) {
            if (p.isIdentical(x, y, z)) return true
        }
        return false
    }

    override fun getRelationship(shape: GeoShape): Int = computeRelationship(shape) { false }

    protected fun equalsPoints(other: PointSetXYZSolid): Boolean {
        if (!super.equals(other) || surfacePoints.size != other.surfacePoints.size) return false
        for (i in surfacePoints.indices) {
            if (surfacePoints[i] != other.surfacePoints[i]) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        for (p in surfacePoints) {
            result = 31 * result + p.hashCode()
        }
        return result
    }

    override fun toString(): String {
        val sb = StringBuilder()
        for (p in surfacePoints) {
            sb.append(' ').append(p).append(' ')
        }
        return "$typeName: {planetmodel=$planetModel, $sb}"
    }
}

/** Degenerate in Y and Z. */
internal class XdYdZSolid(
    planetModel: PlanetModel,
    private val minX: Double,
    private val maxX: Double,
    private val yVal: Double,
    private val zVal: Double,
) : PointSetXYZSolid(
    planetModel,
    run {
        if (maxX - minX < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("X values in wrong order or identical")
        }
        val yPlane = Plane(yUnitVector, -yVal)
        val zPlane = Plane(zUnitVector, -zVal)
        val minXPlane = SidedPlane(maxX, 0.0, 0.0, xUnitVector, -minX)
        val maxXPlane = SidedPlane(minX, 0.0, 0.0, xUnitVector, -maxX)
        yPlane.findIntersections(planetModel, zPlane, minXPlane, maxXPlane) ?: EMPTY_POINTS
    },
    "XdYdZSolid",
) {
    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, minX)
        SerializableObject.writeDouble(output, maxX)
        SerializableObject.writeDouble(output, yVal)
        SerializableObject.writeDouble(output, zVal)
    }

    override fun equals(other: Any?): Boolean = other is XdYdZSolid && equalsPoints(other)
}

/** Degenerate in X and Z. */
internal class dXYdZSolid(
    planetModel: PlanetModel,
    private val xVal: Double,
    private val minY: Double,
    private val maxY: Double,
    private val zVal: Double,
) : PointSetXYZSolid(
    planetModel,
    run {
        if (maxY - minY < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("Y values in wrong order or identical")
        }
        val xPlane = Plane(xUnitVector, -xVal)
        val zPlane = Plane(zUnitVector, -zVal)
        val minYPlane = SidedPlane(0.0, maxY, 0.0, yUnitVector, -minY)
        val maxYPlane = SidedPlane(0.0, minY, 0.0, yUnitVector, -maxY)
        xPlane.findIntersections(planetModel, zPlane, minYPlane, maxYPlane) ?: EMPTY_POINTS
    },
    "dXYdZSolid",
) {
    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, xVal)
        SerializableObject.writeDouble(output, minY)
        SerializableObject.writeDouble(output, maxY)
        SerializableObject.writeDouble(output, zVal)
    }

    override fun equals(other: Any?): Boolean = other is dXYdZSolid && equalsPoints(other)
}

/** Degenerate in X and Y. */
internal class dXdYZSolid(
    planetModel: PlanetModel,
    private val xVal: Double,
    private val yVal: Double,
    private val minZ: Double,
    private val maxZ: Double,
) : PointSetXYZSolid(
    planetModel,
    run {
        if (maxZ - minZ < Vector.MINIMUM_RESOLUTION) {
            throw IllegalArgumentException("Z values in wrong order or identical")
        }
        val xPlane = Plane(xUnitVector, -xVal)
        val yPlane = Plane(yUnitVector, -yVal)
        val minZPlane = SidedPlane(0.0, 0.0, maxZ, zUnitVector, -minZ)
        val maxZPlane = SidedPlane(0.0, 0.0, minZ, zUnitVector, -maxZ)
        xPlane.findIntersections(planetModel, yPlane, minZPlane, maxZPlane) ?: EMPTY_POINTS
    },
    "dXdYZSolid",
) {
    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, xVal)
        SerializableObject.writeDouble(output, yVal)
        SerializableObject.writeDouble(output, minZ)
        SerializableObject.writeDouble(output, maxZ)
    }

    override fun equals(other: Any?): Boolean = other is dXdYZSolid && equalsPoints(other)
}

/** Degenerate in all three dimensions: represents at most a single point on the planet surface. */
internal class dXdYdZSolid(
    planetModel: PlanetModel,
    private val xVal: Double,
    private val yVal: Double,
    private val zVal: Double,
) : BaseXYZSolid(planetModel) {
    private val isOnSurface: Boolean = planetModel.pointOnSurface(xVal, yVal, zVal)
    private val thePoint: GeoPoint? = if (isOnSurface) GeoPoint(xVal, yVal, zVal) else null
    private val edgePoints: Array<GeoPoint> = if (thePoint != null) arrayOf(thePoint) else EMPTY_POINTS

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun isWithin(x: Double, y: Double, z: Double): Boolean {
        val pt = thePoint ?: return false
        return pt.isIdentical(x, y, z)
    }

    override fun getRelationship(shape: GeoShape): Int {
        if (!isOnSurface) return GeoArea.DISJOINT
        return computeRelationship(shape) { false }
    }

    override fun equals(other: Any?): Boolean {
        if (other !is dXdYdZSolid) return false
        if (!super.equals(other) || other.isOnSurface != isOnSurface) return false
        return if (isOnSurface) other.thePoint == thePoint else true
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + (if (isOnSurface) 1 else 0)
        if (thePoint != null) {
            result = 31 * result + thePoint.hashCode()
        }
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, xVal)
        SerializableObject.writeDouble(output, yVal)
        SerializableObject.writeDouble(output, zVal)
    }

    override fun toString(): String =
        "dXdYdZSolid: {planetmodel=$planetModel, isOnSurface=$isOnSurface, thePoint=$thePoint}"
}
