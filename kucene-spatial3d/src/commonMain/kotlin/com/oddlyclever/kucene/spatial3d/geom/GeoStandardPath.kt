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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Standard [GeoPath] across the planet surface with a positive angular half-width corridor.
 */
internal class GeoStandardPath : GeoBasePath {
    private val cutoffAngle: Double
    private val sinAngle: Double
    private val cosAngle: Double
    private val points = ArrayList<GeoPoint>()
    private var rootComponent: PathComponent? = null
    private lateinit var edgePoints: Array<GeoPoint>
    private var isDone = false

    /**
     * Construct a complete path from [pathPoints] on [planetModel] with angular half-width
     * [maxCutoffAngle].
     */
    constructor(
        planetModel: PlanetModel,
        maxCutoffAngle: Double,
        pathPoints: Array<out GeoPoint>,
    ) : this(planetModel, maxCutoffAngle) {
        for (p in pathPoints) {
            points.add(p)
        }
        done()
    }

    /**
     * Construct an incremental path on [planetModel] with angular half-width [maxCutoffAngle] for
     * use with [addPoint] and [done].
     */
    constructor(planetModel: PlanetModel, maxCutoffAngle: Double) : super(planetModel) {
        require(maxCutoffAngle > 0.0 && maxCutoffAngle <= PI * 0.5) {
            "Cutoff angle out of bounds"
        }
        this.cutoffAngle = maxCutoffAngle
        this.cosAngle = cos(maxCutoffAngle)
        this.sinAngle = sin(maxCutoffAngle)
    }

    /**
     * Append a point at geodetic [lat] and [lon] (radians) before [done] is called.
     */
    fun addPoint(lat: Double, lon: Double) {
        check(!isDone) { "Can't call addPoint() if done() already called" }
        points.add(GeoPoint(planetModel, lat, lon))
    }

    /**
     * Finalize path segments, endpoint circles, and the balanced bounding tree.
     */
    fun done() {
        check(!isDone) { "Can't call done() twice" }
        require(points.isNotEmpty()) { "Path must have at least one point" }
        isDone = true

        val endPoints = ArrayList<SegmentEndpoint>(points.size)
        val segments = ArrayList<PathSegment>(points.size)

        val cutoffOffset = sinAngle * planetModel.getMinimumMagnitude()

        var lastPoint: GeoPoint? = null
        var lastComponent: PathComponent? = null
        for (end in points) {
            if (lastPoint != null) {
                val normalizedConnectingPlane = Plane(lastPoint, end)
                val newComponent =
                    PathSegment(
                        planetModel,
                        lastComponent,
                        lastPoint,
                        end,
                        normalizedConnectingPlane,
                        cutoffOffset,
                    )
                segments.add(newComponent)
                lastComponent = newComponent
            }
            lastPoint = end
        }

        if (segments.isEmpty()) {
            val lat = points[0].getLatitude()
            val lon = points[0].getLongitude()
            var upperLat = lat + cutoffAngle
            var upperLon = lon
            if (upperLat > PI * 0.5) {
                upperLon += PI
                if (upperLon > PI) {
                    upperLon -= 2.0 * PI
                }
                upperLat = PI - upperLat
            }
            var lowerLat = lat - cutoffAngle
            var lowerLon = lon
            if (lowerLat < -PI * 0.5) {
                lowerLon += PI
                if (lowerLon > PI) {
                    lowerLon -= 2.0 * PI
                }
                lowerLat = -PI - lowerLat
            }
            val upperPoint = GeoPoint(planetModel, upperLat, upperLon)
            val lowerPoint = GeoPoint(planetModel, lowerLat, lowerLon)
            val point = points[0]

            val normalPlane = Plane.constructNormalizedZPlane(upperPoint, lowerPoint, point)!!
            val onlyEndpoint =
                CircleSegmentEndpoint(planetModel, null, point, normalPlane, upperPoint, lowerPoint)
            endPoints.add(onlyEndpoint)
            edgePoints = arrayOf(onlyEndpoint.circlePlane.getSampleIntersectionPoint(planetModel, normalPlane)!!)
        } else {
            for (i in segments.indices) {
                val currentSegment = segments[i]
                if (i == 0) {
                    val startEndpoint =
                        CutoffSingleCircleSegmentEndpoint(
                            planetModel,
                            null,
                            currentSegment.start,
                            currentSegment.startCutoffPlane,
                            currentSegment.ULHC,
                            currentSegment.LLHC,
                        )
                    endPoints.add(startEndpoint)
                    edgePoints = arrayOf(currentSegment.ULHC)
                    continue
                }

                val prevSegment = segments[i - 1]
                endPoints.add(
                    CutoffDualCircleSegmentEndpoint(
                        planetModel,
                        prevSegment,
                        currentSegment.start,
                        prevSegment.endCutoffPlane,
                        currentSegment.startCutoffPlane,
                        prevSegment.URHC,
                        prevSegment.LRHC,
                        currentSegment.ULHC,
                        currentSegment.LLHC,
                    ),
                )
            }
            val lastSegment = segments[segments.size - 1]
            endPoints.add(
                CutoffSingleCircleSegmentEndpoint(
                    planetModel,
                    lastSegment,
                    lastSegment.end,
                    lastSegment.endCutoffPlane,
                    lastSegment.URHC,
                    lastSegment.LRHC,
                ),
            )
        }

        val treeBuilder = TreeBuilder(segments.size + endPoints.size)
        treeBuilder.addComponent(endPoints[0])
        for (i in segments.indices) {
            treeBuilder.addComponent(segments[i])
            treeBuilder.addComponent(endPoints[i + 1])
        }
        rootComponent = treeBuilder.getRoot()
    }

    override fun computePathCenterDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val root = rootComponent ?: return Double.POSITIVE_INFINITY
        return distanceStyle.fromAggregationForm(root.pathCenterDistance(distanceStyle, x, y, z))
    }

    override fun computeNearestDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val root = rootComponent ?: return Double.POSITIVE_INFINITY
        val distancePair = root.nearestDistance(distanceStyle, x, y, z)
            ?: return Double.POSITIVE_INFINITY
        return distanceStyle.fromAggregationForm(distancePair.distanceAlongPath)
    }

    override fun distance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val root = rootComponent ?: return Double.POSITIVE_INFINITY
        return distanceStyle.fromAggregationForm(root.distance(distanceStyle, x, y, z))
    }

    override fun deltaDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val root = rootComponent ?: return Double.POSITIVE_INFINITY
        return distanceStyle.fromAggregationForm(root.pathDeltaDistance(distanceStyle, x, y, z))
    }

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
        val root = rootComponent ?: return Double.POSITIVE_INFINITY
        return distanceStyle.fromAggregationForm(root.outsideDistance(distanceStyle, x, y, z))
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        rootComponent?.isWithin(x, y, z) ?: false

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean {
        val root = rootComponent ?: return false
        return root.intersects(plane, null, notablePoints, bounds)
    }

    override fun intersects(geoShape: GeoShape): Boolean =
        rootComponent?.intersects(geoShape) ?: false

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        rootComponent?.getBounds(bounds)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GeoStandardPath) return false
        if (!super.equals(other)) return false
        if (cutoffAngle != other.cutoffAngle) return false
        return points == other.points
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        val temp = cutoffAngle.toBits()
        result = 31 * result + (temp xor (temp ushr 32)).toInt()
        result = 31 * result + points.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, cutoffAngle)
        SerializableObject.writePointArray(output, points)
    }

    override fun toString(): String =
        "GeoStandardPath: {planetmodel=$planetModel, width=$cutoffAngle(${cutoffAngle * 180.0 / PI}), points={$points}}"

    private class DistancePair(
        val pathCenterDistance: Double,
        val distanceAlongPath: Double,
    ) {
        override fun toString(): String =
            "DistancePair: pathCenterDistance=$pathCenterDistance,distanceAlongPath=$distanceAlongPath"
    }

    private interface PathComponent {
        fun isWithin(point: Vector): Boolean

        fun isWithin(x: Double, y: Double, z: Double): Boolean

        fun isWithinSection(point: Vector): Boolean

        fun isWithinSection(x: Double, y: Double, z: Double): Boolean

        fun getStartingDistance(distanceStyle: DistanceStyle): Double

        fun fullPathDistance(distanceStyle: DistanceStyle): Double

        fun distance(distanceStyle: DistanceStyle, x: Double, y: Double, z: Double): Double

        fun nearestDistance(distanceStyle: DistanceStyle, x: Double, y: Double, z: Double): DistancePair?

        fun pathDistance(distanceStyle: DistanceStyle, x: Double, y: Double, z: Double): Double

        fun pathDeltaDistance(distanceStyle: DistanceStyle, x: Double, y: Double, z: Double): Double

        fun nearestPathDistance(distanceStyle: DistanceStyle, x: Double, y: Double, z: Double): Double

        fun pathCenterDistance(distanceStyle: DistanceStyle, x: Double, y: Double, z: Double): Double

        fun outsideDistance(distanceStyle: DistanceStyle, x: Double, y: Double, z: Double): Double

        fun intersects(
            p: Plane,
            planeBounds: XYZBounds?,
            notablePoints: Array<GeoPoint>,
            bounds: Array<out Membership>,
        ): Boolean

        fun intersects(geoShape: GeoShape): Boolean

        fun getBounds(bounds: Bounds)
    }

    private class PathNode(
        val child1: PathComponent,
        val child2: PathComponent,
    ) : PathComponent {
        val bounds: XYZBounds = XYZBounds()

        init {
            child1.getBounds(bounds)
            child2.getBounds(bounds)
        }

        override fun isWithin(point: Vector): Boolean = isWithin(point.x, point.y, point.z)

        override fun isWithin(x: Double, y: Double, z: Double): Boolean {
            val minX = bounds.getMinimumX()
            val maxX = bounds.getMaximumX()
            val minY = bounds.getMinimumY()
            val maxY = bounds.getMaximumY()
            val minZ = bounds.getMinimumZ()
            val maxZ = bounds.getMaximumZ()
            if ((minX != null && x < minX) ||
                (maxX != null && x > maxX) ||
                (minY != null && y < minY) ||
                (maxY != null && y > maxY) ||
                (minZ != null && z < minZ) ||
                (maxZ != null && z > maxZ)
            ) {
                return false
            }
            return child1.isWithin(x, y, z) || child2.isWithin(x, y, z)
        }

        override fun isWithinSection(point: Vector): Boolean =
            child1.isWithinSection(point) || child2.isWithinSection(point)

        override fun isWithinSection(x: Double, y: Double, z: Double): Boolean =
            child1.isWithinSection(x, y, z) || child2.isWithinSection(x, y, z)

        override fun getStartingDistance(distanceStyle: DistanceStyle): Double =
            child1.getStartingDistance(distanceStyle)

        override fun distance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithin(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            return min(
                child1.distance(distanceStyle, x, y, z),
                child2.distance(distanceStyle, x, y, z),
            )
        }

        override fun nearestDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): DistancePair? {
            val firstChildDistance = child1.nearestDistance(distanceStyle, x, y, z)
            val secondChildDistance = child2.nearestDistance(distanceStyle, x, y, z)

            if (firstChildDistance == null) {
                return secondChildDistance
            } else if (secondChildDistance == null) {
                return firstChildDistance
            }

            return when {
                firstChildDistance.pathCenterDistance < secondChildDistance.pathCenterDistance ->
                    firstChildDistance
                secondChildDistance.pathCenterDistance < firstChildDistance.pathCenterDistance ->
                    secondChildDistance
                firstChildDistance.distanceAlongPath < secondChildDistance.distanceAlongPath ->
                    firstChildDistance
                else -> secondChildDistance
            }
        }

        override fun fullPathDistance(distanceStyle: DistanceStyle): Double =
            distanceStyle.aggregateDistances(
                child1.fullPathDistance(distanceStyle),
                child2.fullPathDistance(distanceStyle),
            )

        override fun pathDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithin(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            return min(
                child1.pathDistance(distanceStyle, x, y, z),
                distanceStyle.aggregateDistances(
                    child1.fullPathDistance(distanceStyle),
                    child2.pathDistance(distanceStyle, x, y, z),
                ),
            )
        }

        override fun pathDeltaDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithin(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            return min(
                child1.pathDeltaDistance(distanceStyle, x, y, z),
                child2.pathDeltaDistance(distanceStyle, x, y, z),
            )
        }

        override fun nearestPathDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double =
            min(
                child1.nearestPathDistance(distanceStyle, x, y, z),
                child2.nearestPathDistance(distanceStyle, x, y, z),
            )

        override fun pathCenterDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double =
            min(
                child1.pathCenterDistance(distanceStyle, x, y, z),
                child2.pathCenterDistance(distanceStyle, x, y, z),
            )

        override fun outsideDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double =
            min(
                child1.outsideDistance(distanceStyle, x, y, z),
                child2.outsideDistance(distanceStyle, x, y, z),
            )

        override fun intersects(
            p: Plane,
            planeBounds: XYZBounds?,
            notablePoints: Array<GeoPoint>,
            bounds: Array<out Membership>,
        ): Boolean {
            if (planeBounds != null && !planeBounds.overlaps(this.bounds)) {
                return false
            }
            return child1.intersects(p, planeBounds, notablePoints, bounds) ||
                child2.intersects(p, planeBounds, notablePoints, bounds)
        }

        override fun intersects(geoShape: GeoShape): Boolean =
            child1.intersects(geoShape) || child2.intersects(geoShape)

        override fun getBounds(bounds: Bounds) {
            if (bounds is XYZBounds) {
                this.bounds.addBounds(bounds)
            } else {
                child1.getBounds(bounds)
                child2.getBounds(bounds)
            }
        }

        override fun toString(): String = "PathNode ($child1) ($child2)"
    }

    private interface SegmentEndpoint : PathComponent

    private open class BaseSegmentEndpoint(
        planetModel: PlanetModel,
        val previous: PathComponent?,
        val point: GeoPoint,
    ) : GeoBaseBounds(planetModel), SegmentEndpoint {
        override fun isWithin(point: Vector): Boolean = false

        override fun isWithin(x: Double, y: Double, z: Double): Boolean = false

        override fun isWithinSection(x: Double, y: Double, z: Double): Boolean = true

        override fun isWithinSection(point: Vector): Boolean = true

        override fun getStartingDistance(distanceStyle: DistanceStyle): Double {
            val prev = previous ?: return distanceStyle.toAggregationForm(0.0)
            return distanceStyle.aggregateDistances(
                prev.getStartingDistance(distanceStyle),
                prev.fullPathDistance(distanceStyle),
            )
        }

        override fun distance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithin(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            val startingDistance = getStartingDistance(distanceStyle)
            val pathDistance = pathDistance(distanceStyle, x, y, z)
            return distanceStyle.aggregateDistances(startingDistance, pathDistance)
        }

        override fun nearestDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): DistancePair? {
            if (!isWithinSection(x, y, z)) {
                return null
            }
            return DistancePair(
                pathCenterDistance(distanceStyle, x, y, z),
                distanceStyle.aggregateDistances(
                    getStartingDistance(distanceStyle),
                    nearestPathDistance(distanceStyle, x, y, z),
                ),
            )
        }

        override fun fullPathDistance(distanceStyle: DistanceStyle): Double =
            distanceStyle.toAggregationForm(0.0)

        override fun pathDeltaDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithin(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            val theDistance =
                distanceStyle.toAggregationForm(distanceStyle.computeDistance(point, x, y, z))
            return distanceStyle.aggregateDistances(theDistance, theDistance)
        }

        override fun pathDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithin(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            return distanceStyle.toAggregationForm(distanceStyle.computeDistance(point, x, y, z))
        }

        override fun nearestPathDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithinSection(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            return distanceStyle.toAggregationForm(0.0)
        }

        override fun pathCenterDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithinSection(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            return distanceStyle.toAggregationForm(distanceStyle.computeDistance(point, x, y, z))
        }

        override fun outsideDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double = distanceStyle.toAggregationForm(distanceStyle.computeDistance(point, x, y, z))

        override fun intersects(
            p: Plane,
            planeBounds: XYZBounds?,
            notablePoints: Array<GeoPoint>,
            bounds: Array<out Membership>,
        ): Boolean = false

        override fun intersects(geoShape: GeoShape): Boolean = false

        override fun getBounds(bounds: Bounds) {
            super.getBounds(bounds)
            bounds.addPoint(point)
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is BaseSegmentEndpoint) return false
            return point == other.point && planetModel == other.planetModel
        }

        override fun hashCode(): Int = point.hashCode() + planetModel.hashCode()

        override fun toString(): String = "SegmentEndpoint ($point)"

        companion object {
            val NO_MEMBERSHIP: Array<Membership> = emptyArray()
        }
    }

    private open class CircleSegmentEndpoint : BaseSegmentEndpoint {
        val circlePlane: SidedPlane

        constructor(
            planetModel: PlanetModel,
            previous: PathComponent?,
            point: GeoPoint,
            upperPoint: GeoPoint,
            lowerPoint: GeoPoint,
        ) : super(planetModel, previous, point) {
            this.circlePlane = SidedPlane.constructSidedPlaneFromTwoPoints(point, upperPoint, lowerPoint)
        }

        constructor(
            planetModel: PlanetModel,
            previous: PathComponent?,
            point: GeoPoint,
            normalPlane: Plane,
            upperPoint: GeoPoint,
            lowerPoint: GeoPoint,
        ) : super(planetModel, previous, point) {
            this.circlePlane =
                SidedPlane.constructNormalizedPerpendicularSidedPlane(
                    point,
                    normalPlane,
                    upperPoint,
                    lowerPoint,
                )!!
        }

        protected constructor(
            planetModel: PlanetModel,
            previous: PathComponent?,
            point: GeoPoint,
            circlePlane: SidedPlane,
        ) : super(planetModel, previous, point) {
            this.circlePlane = circlePlane
        }

        override fun isWithin(point: Vector): Boolean = circlePlane.isWithin(point)

        override fun isWithin(x: Double, y: Double, z: Double): Boolean =
            circlePlane.isWithin(x, y, z)

        override fun intersects(
            p: Plane,
            planeBounds: XYZBounds?,
            notablePoints: Array<GeoPoint>,
            bounds: Array<out Membership>,
        ): Boolean = circlePlane.intersects(planetModel, p, notablePoints, circlePoints, bounds)

        override fun intersects(geoShape: GeoShape): Boolean =
            geoShape.intersects(circlePlane, circlePoints)

        override fun getBounds(bounds: Bounds) {
            super.getBounds(bounds)
            bounds.addPlane(planetModel, circlePlane)
        }

        override fun toString(): String = "CircleSegmentEndpoint: ${super.toString()}"

        companion object {
            val circlePoints: Array<GeoPoint> = emptyArray()
        }
    }

    private class CutoffSingleCircleSegmentEndpoint(
        planetModel: PlanetModel,
        previous: PathComponent?,
        point: GeoPoint,
        cutoffPlane: SidedPlane,
        topEdgePoint: GeoPoint,
        bottomEdgePoint: GeoPoint,
    ) : CircleSegmentEndpoint(planetModel, previous, point, topEdgePoint, bottomEdgePoint) {
        private val cutoffPlane: SidedPlane = SidedPlane(cutoffPlane)
        private val cutoffPlanes: Array<Membership> = arrayOf(this.cutoffPlane)
        private val notablePoints: Array<GeoPoint> = arrayOf(topEdgePoint, bottomEdgePoint)

        override fun isWithin(point: Vector): Boolean =
            cutoffPlane.isWithin(point) && super.isWithin(point)

        override fun isWithin(x: Double, y: Double, z: Double): Boolean =
            cutoffPlane.isWithin(x, y, z) && super.isWithin(x, y, z)

        override fun isWithinSection(point: Vector): Boolean = cutoffPlane.isWithin(point)

        override fun isWithinSection(x: Double, y: Double, z: Double): Boolean =
            cutoffPlane.isWithin(x, y, z)

        override fun intersects(
            p: Plane,
            planeBounds: XYZBounds?,
            notablePoints: Array<GeoPoint>,
            bounds: Array<out Membership>,
        ): Boolean =
            circlePlane.intersects(
                planetModel,
                p,
                notablePoints,
                this.notablePoints,
                bounds,
                *this.cutoffPlanes,
            )

        override fun intersects(geoShape: GeoShape): Boolean =
            geoShape.intersects(circlePlane, this.notablePoints, *this.cutoffPlanes)

        override fun nearestPathDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithinSection(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            return super.nearestPathDistance(distanceStyle, x, y, z)
        }

        override fun pathCenterDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithinSection(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            return super.pathCenterDistance(distanceStyle, x, y, z)
        }

        override fun getBounds(bounds: Bounds) {
            super.getBounds(bounds)
            bounds.addPlane(planetModel, circlePlane, cutoffPlane)
            bounds.addPlane(planetModel, cutoffPlane, circlePlane)
            bounds.addIntersection(planetModel, circlePlane, cutoffPlane)
            bounds.addIntersection(planetModel, cutoffPlane, circlePlane)
        }

        override fun toString(): String = "CutoffSingleCircleSegmentEndpoint: ${super.toString()}"
    }

    private class CutoffDualCircleSegmentEndpoint(
        planetModel: PlanetModel,
        previous: PathComponent?,
        point: GeoPoint,
        prevCutoffPlane: SidedPlane,
        nextCutoffPlane: SidedPlane,
        prevURHC: GeoPoint,
        prevLRHC: GeoPoint,
        currentULHC: GeoPoint,
        currentLLHC: GeoPoint,
    ) : BaseSegmentEndpoint(planetModel, previous, point) {
        val circlePlane1: SidedPlane
        val circlePlane2: SidedPlane
        val notablePoints1: Array<GeoPoint>
        val notablePoints2: Array<GeoPoint>
        val boundaryPlane1: SidedPlane = SidedPlane(prevCutoffPlane)
        val boundaryPlane2: SidedPlane = SidedPlane(nextCutoffPlane)
        val cutoffPlanes: Array<Membership> = arrayOf(boundaryPlane1, boundaryPlane2)

        init {
            if (!prevCutoffPlane.isWithin(currentULHC)) {
                circlePlane1 =
                    SidedPlane.constructNormalizedThreePointSidedPlane(
                        point,
                        prevURHC,
                        prevLRHC,
                        currentULHC,
                    )!!
                notablePoints1 = arrayOf(prevURHC, prevLRHC, currentULHC)
            } else if (!prevCutoffPlane.isWithin(currentLLHC)) {
                circlePlane1 =
                    SidedPlane.constructNormalizedThreePointSidedPlane(
                        point,
                        prevURHC,
                        prevLRHC,
                        currentLLHC,
                    )!!
                notablePoints1 = arrayOf(prevURHC, prevLRHC, currentLLHC)
            } else {
                circlePlane1 = SidedPlane.constructSidedPlaneFromTwoPoints(point, prevURHC, prevLRHC)
                notablePoints1 = arrayOf(prevURHC, prevLRHC)
            }

            if (!nextCutoffPlane.isWithin(prevURHC)) {
                circlePlane2 =
                    SidedPlane.constructNormalizedThreePointSidedPlane(
                        point,
                        currentULHC,
                        currentLLHC,
                        prevURHC,
                    )!!
                notablePoints2 = arrayOf(currentULHC, currentLLHC, prevURHC)
            } else if (!nextCutoffPlane.isWithin(prevLRHC)) {
                circlePlane2 =
                    SidedPlane.constructNormalizedThreePointSidedPlane(
                        point,
                        currentULHC,
                        currentLLHC,
                        prevLRHC,
                    )!!
                notablePoints2 = arrayOf(currentULHC, currentLLHC, prevLRHC)
            } else {
                circlePlane2 =
                    SidedPlane.constructSidedPlaneFromTwoPoints(point, currentULHC, currentLLHC)
                notablePoints2 = arrayOf(currentULHC, currentLLHC)
            }
        }

        override fun isWithin(point: Vector): Boolean {
            for (m in cutoffPlanes) {
                if (!m.isWithin(point)) {
                    return false
                }
            }
            return circlePlane1.isWithin(point) || circlePlane2.isWithin(point)
        }

        override fun isWithin(x: Double, y: Double, z: Double): Boolean {
            for (m in cutoffPlanes) {
                if (!m.isWithin(x, y, z)) {
                    return false
                }
            }
            return circlePlane1.isWithin(x, y, z) || circlePlane2.isWithin(x, y, z)
        }

        override fun isWithinSection(point: Vector): Boolean {
            for (m in cutoffPlanes) {
                if (!m.isWithin(point)) {
                    return false
                }
            }
            return true
        }

        override fun isWithinSection(x: Double, y: Double, z: Double): Boolean {
            for (m in cutoffPlanes) {
                if (!m.isWithin(x, y, z)) {
                    return false
                }
            }
            return true
        }

        override fun intersects(
            p: Plane,
            planeBounds: XYZBounds?,
            notablePoints: Array<GeoPoint>,
            bounds: Array<out Membership>,
        ): Boolean =
            circlePlane1.intersects(
                planetModel,
                p,
                notablePoints,
                this.notablePoints1,
                bounds,
                *this.cutoffPlanes,
            ) || circlePlane2.intersects(
                planetModel,
                p,
                notablePoints,
                this.notablePoints2,
                bounds,
                *this.cutoffPlanes,
            )

        override fun intersects(geoShape: GeoShape): Boolean =
            geoShape.intersects(circlePlane1, this.notablePoints1, *this.cutoffPlanes) ||
                geoShape.intersects(circlePlane2, this.notablePoints2, *this.cutoffPlanes)

        override fun nearestPathDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithinSection(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            return super.nearestPathDistance(distanceStyle, x, y, z)
        }

        override fun pathCenterDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithinSection(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            return super.pathCenterDistance(distanceStyle, x, y, z)
        }

        override fun getBounds(bounds: Bounds) {
            super.getBounds(bounds)
            bounds.addPlane(planetModel, circlePlane1, boundaryPlane1, boundaryPlane2)
            bounds.addPlane(planetModel, circlePlane2, boundaryPlane1, boundaryPlane2)
            bounds.addPlane(planetModel, boundaryPlane1, circlePlane1, boundaryPlane2)
            bounds.addPlane(planetModel, boundaryPlane1, circlePlane2, boundaryPlane2)
            bounds.addPlane(planetModel, boundaryPlane2, circlePlane1, boundaryPlane1)
            bounds.addPlane(planetModel, boundaryPlane2, circlePlane2, boundaryPlane1)
            bounds.addIntersection(planetModel, circlePlane1, boundaryPlane1, boundaryPlane2)
            bounds.addIntersection(planetModel, circlePlane1, boundaryPlane2, boundaryPlane1)
            bounds.addIntersection(planetModel, circlePlane2, boundaryPlane1, boundaryPlane2)
            bounds.addIntersection(planetModel, circlePlane2, boundaryPlane2, boundaryPlane1)
        }

        override fun toString(): String = "CutoffDualCircleSegmentEndpoint: ${super.toString()}"
    }

    private class PathSegment(
        planetModel: PlanetModel,
        val previous: PathComponent?,
        val start: GeoPoint,
        val end: GeoPoint,
        val normalizedConnectingPlane: Plane,
        planeBoundingOffset: Double,
    ) : GeoBaseBounds(planetModel), PathComponent {
        @Volatile
        private var startDistanceCache: Map<DistanceStyle, Double> = emptyMap()

        val upperConnectingPlane: SidedPlane =
            SidedPlane(start, normalizedConnectingPlane, -planeBoundingOffset)
        val lowerConnectingPlane: SidedPlane =
            SidedPlane(start, normalizedConnectingPlane, planeBoundingOffset)
        val startCutoffPlane: SidedPlane = SidedPlane(end, normalizedConnectingPlane, start)
        val endCutoffPlane: SidedPlane = SidedPlane(start, normalizedConnectingPlane, end)

        val URHC: GeoPoint
        val LRHC: GeoPoint
        val ULHC: GeoPoint
        val LLHC: GeoPoint

        val upperConnectingPlanePoints: Array<GeoPoint>
        val lowerConnectingPlanePoints: Array<GeoPoint>

        init {
            ULHC =
                findBoundaryCorner(
                    upperConnectingPlane,
                    startCutoffPlane,
                    lowerConnectingPlane,
                    endCutoffPlane,
                )
            URHC =
                findBoundaryCorner(
                    upperConnectingPlane,
                    endCutoffPlane,
                    lowerConnectingPlane,
                    startCutoffPlane,
                )
            LLHC =
                findBoundaryCorner(
                    lowerConnectingPlane,
                    startCutoffPlane,
                    upperConnectingPlane,
                    endCutoffPlane,
                )
            LRHC =
                findBoundaryCorner(
                    lowerConnectingPlane,
                    endCutoffPlane,
                    upperConnectingPlane,
                    startCutoffPlane,
                )
            upperConnectingPlanePoints = arrayOf(ULHC, URHC)
            lowerConnectingPlanePoints = arrayOf(LLHC, LRHC)
        }

        private fun findBoundaryCorner(
            primaryPlane: Plane,
            cutoffPlane: Plane,
            bound1: Membership,
            bound2: Membership,
        ): GeoPoint {
            val pts = primaryPlane.findIntersections(planetModel, cutoffPlane, bound1, bound2)
                ?: emptyArray()
            if (pts.isEmpty()) {
                throw IllegalArgumentException(
                    "Some segment boundary points are off the ellipsoid; path too wide",
                )
            }
            if (pts.size > 1) {
                throw IllegalArgumentException("Ambiguous boundary points; path too short")
            }
            return pts[0]
        }

        override fun fullPathDistance(distanceStyle: DistanceStyle): Double =
            distanceStyle.toAggregationForm(
                distanceStyle.computeDistance(start, end.x, end.y, end.z),
            )

        override fun isWithin(x: Double, y: Double, z: Double): Boolean =
            startCutoffPlane.isWithin(x, y, z) &&
                endCutoffPlane.isWithin(x, y, z) &&
                upperConnectingPlane.isWithin(x, y, z) &&
                lowerConnectingPlane.isWithin(x, y, z)

        override fun isWithin(point: Vector): Boolean = isWithin(point.x, point.y, point.z)

        override fun isWithinSection(point: Vector): Boolean =
            startCutoffPlane.isWithin(point) && endCutoffPlane.isWithin(point)

        override fun isWithinSection(x: Double, y: Double, z: Double): Boolean =
            startCutoffPlane.isWithin(x, y, z) && endCutoffPlane.isWithin(x, y, z)

        override fun getStartingDistance(distanceStyle: DistanceStyle): Double {
            startDistanceCache[distanceStyle]?.let { return it }
            val dist = computeStartingDistance(distanceStyle)
            val updated = HashMap(startDistanceCache)
            updated[distanceStyle] = dist
            startDistanceCache = updated
            return dist
        }

        override fun distance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithin(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            val startingDistance = getStartingDistance(distanceStyle)
            val pathDist = pathDistance(distanceStyle, x, y, z)
            return distanceStyle.fromAggregationForm(
                distanceStyle.aggregateDistances(startingDistance, pathDist),
            )
        }

        override fun nearestDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): DistancePair? {
            if (!isWithinSection(x, y, z)) {
                return null
            }
            return DistancePair(
                pathCenterDistance(distanceStyle, x, y, z),
                distanceStyle.aggregateDistances(
                    getStartingDistance(distanceStyle),
                    nearestPathDistance(distanceStyle, x, y, z),
                ),
            )
        }

        private fun computeStartingDistance(distanceStyle: DistanceStyle): Double {
            val prev = previous ?: return 0.0
            return distanceStyle.aggregateDistances(
                prev.getStartingDistance(distanceStyle),
                prev.fullPathDistance(distanceStyle),
            )
        }

        /**
         * Intersect [normalizedConnectingPlane] with the perpendicular plane through the origin and
         * `(x, y, z)`, returning `null` if `(x, y, z)` lies at a pole of the connecting plane.
         */
        private fun findPerpIntersectionPoint(x: Double, y: Double, z: Double): GeoPoint? {
            val perpX = normalizedConnectingPlane.y * z - normalizedConnectingPlane.z * y
            val perpY = normalizedConnectingPlane.z * x - normalizedConnectingPlane.x * z
            val perpZ = normalizedConnectingPlane.x * y - normalizedConnectingPlane.y * x
            val magnitude = sqrt(perpX * perpX + perpY * perpY + perpZ * perpZ)
            if (abs(magnitude) < Vector.MINIMUM_RESOLUTION) {
                return null
            }
            val normFactor = 1.0 / magnitude
            val normalizedPerpPlane =
                Plane(perpX * normFactor, perpY * normFactor, perpZ * normFactor, 0.0)
            val intersectionPoints =
                normalizedConnectingPlane.findIntersections(planetModel, normalizedPerpPlane)
                    ?: emptyArray()
            return when {
                intersectionPoints.isEmpty() ->
                    throw RuntimeException(
                        "Can't find world intersection for point x=$x y=$y z=$z",
                    )
                intersectionPoints.size == 1 -> intersectionPoints[0]
                startCutoffPlane.isWithin(intersectionPoints[0]) &&
                    endCutoffPlane.isWithin(intersectionPoints[0]) -> intersectionPoints[0]
                startCutoffPlane.isWithin(intersectionPoints[1]) &&
                    endCutoffPlane.isWithin(intersectionPoints[1]) -> intersectionPoints[1]
                else ->
                    throw RuntimeException(
                        "Can't find world intersection for point x=$x y=$y z=$z",
                    )
            }
        }

        override fun pathCenterDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithinSection(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            val thePoint =
                findPerpIntersectionPoint(x, y, z)
                    ?: return distanceStyle.computeDistance(start, x, y, z)
            return distanceStyle.toAggregationForm(distanceStyle.computeDistance(thePoint, x, y, z))
        }

        override fun nearestPathDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithinSection(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            val thePoint =
                findPerpIntersectionPoint(x, y, z)
                    ?: return distanceStyle.toAggregationForm(0.0)
            return distanceStyle.toAggregationForm(
                distanceStyle.computeDistance(start, thePoint.x, thePoint.y, thePoint.z),
            )
        }

        override fun pathDeltaDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithin(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            val thePoint = findPerpIntersectionPoint(x, y, z)
            if (thePoint == null) {
                val theDistance = distanceStyle.computeDistance(start, x, y, z)
                return distanceStyle.aggregateDistances(theDistance, theDistance)
            }
            val theDistance =
                distanceStyle.toAggregationForm(distanceStyle.computeDistance(thePoint, x, y, z))
            return distanceStyle.aggregateDistances(theDistance, theDistance)
        }

        override fun pathDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            if (!isWithin(x, y, z)) {
                return Double.POSITIVE_INFINITY
            }
            val thePoint =
                findPerpIntersectionPoint(x, y, z)
                    ?: return distanceStyle.toAggregationForm(
                        distanceStyle.computeDistance(start, x, y, z),
                    )
            return distanceStyle.aggregateDistances(
                distanceStyle.toAggregationForm(distanceStyle.computeDistance(thePoint, x, y, z)),
                distanceStyle.toAggregationForm(
                    distanceStyle.computeDistance(start, thePoint.x, thePoint.y, thePoint.z),
                ),
            )
        }

        override fun outsideDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            val upperDistance =
                distanceStyle.computeDistance(
                    planetModel,
                    upperConnectingPlane,
                    x,
                    y,
                    z,
                    lowerConnectingPlane,
                    startCutoffPlane,
                    endCutoffPlane,
                )
            val lowerDistance =
                distanceStyle.computeDistance(
                    planetModel,
                    lowerConnectingPlane,
                    x,
                    y,
                    z,
                    upperConnectingPlane,
                    startCutoffPlane,
                    endCutoffPlane,
                )
            val startDistance =
                distanceStyle.computeDistance(
                    planetModel,
                    startCutoffPlane,
                    x,
                    y,
                    z,
                    endCutoffPlane,
                    lowerConnectingPlane,
                    upperConnectingPlane,
                )
            val endDistance =
                distanceStyle.computeDistance(
                    planetModel,
                    endCutoffPlane,
                    x,
                    y,
                    z,
                    startCutoffPlane,
                    lowerConnectingPlane,
                    upperConnectingPlane,
                )
            val ulhcDistance = distanceStyle.computeDistance(ULHC, x, y, z)
            val urhcDistance = distanceStyle.computeDistance(URHC, x, y, z)
            val llhcDistance = distanceStyle.computeDistance(LLHC, x, y, z)
            val lrhcDistance = distanceStyle.computeDistance(LRHC, x, y, z)
            return distanceStyle.toAggregationForm(
                min(
                    min(min(upperDistance, lowerDistance), min(startDistance, endDistance)),
                    min(min(ulhcDistance, urhcDistance), min(llhcDistance, lrhcDistance)),
                ),
            )
        }

        override fun intersects(
            p: Plane,
            planeBounds: XYZBounds?,
            notablePoints: Array<GeoPoint>,
            bounds: Array<out Membership>,
        ): Boolean =
            upperConnectingPlane.intersects(
                planetModel,
                p,
                notablePoints,
                upperConnectingPlanePoints,
                bounds,
                lowerConnectingPlane,
                startCutoffPlane,
                endCutoffPlane,
            ) || lowerConnectingPlane.intersects(
                planetModel,
                p,
                notablePoints,
                lowerConnectingPlanePoints,
                bounds,
                upperConnectingPlane,
                startCutoffPlane,
                endCutoffPlane,
            )

        override fun intersects(geoShape: GeoShape): Boolean =
            geoShape.intersects(
                upperConnectingPlane,
                upperConnectingPlanePoints,
                lowerConnectingPlane,
                startCutoffPlane,
                endCutoffPlane,
            ) || geoShape.intersects(
                lowerConnectingPlane,
                lowerConnectingPlanePoints,
                upperConnectingPlane,
                startCutoffPlane,
                endCutoffPlane,
            )

        override fun getBounds(bounds: Bounds) {
            super.getBounds(bounds)
            bounds
                .addPoint(start)
                .addPoint(end)
                .addPoint(ULHC)
                .addPoint(URHC)
                .addPoint(LRHC)
                .addPoint(LLHC)
                .addPlane(
                    planetModel,
                    upperConnectingPlane,
                    lowerConnectingPlane,
                    startCutoffPlane,
                    endCutoffPlane,
                )
                .addPlane(
                    planetModel,
                    lowerConnectingPlane,
                    upperConnectingPlane,
                    startCutoffPlane,
                    endCutoffPlane,
                )
                .addPlane(
                    planetModel,
                    startCutoffPlane,
                    endCutoffPlane,
                    upperConnectingPlane,
                    lowerConnectingPlane,
                )
                .addPlane(
                    planetModel,
                    endCutoffPlane,
                    startCutoffPlane,
                    upperConnectingPlane,
                    lowerConnectingPlane,
                )
                .addIntersection(
                    planetModel,
                    upperConnectingPlane,
                    startCutoffPlane,
                    lowerConnectingPlane,
                    endCutoffPlane,
                )
                .addIntersection(
                    planetModel,
                    startCutoffPlane,
                    lowerConnectingPlane,
                    endCutoffPlane,
                    upperConnectingPlane,
                )
                .addIntersection(
                    planetModel,
                    lowerConnectingPlane,
                    endCutoffPlane,
                    upperConnectingPlane,
                    startCutoffPlane,
                )
                .addIntersection(
                    planetModel,
                    endCutoffPlane,
                    upperConnectingPlane,
                    startCutoffPlane,
                    lowerConnectingPlane,
                )
        }

        override fun toString(): String = "PathSegment ($ULHC, $URHC, $LRHC, $LLHC)"
    }

    private class TreeBuilder(max: Int) {
        private val componentStack = ArrayList<PathComponent>(max)
        private val depthStack = IntArray(max)
        private var depthSize = 0

        fun addComponent(component: PathComponent) {
            componentStack.add(component)
            depthStack[depthSize++] = 0
            while (depthSize >= 2 && depthStack[depthSize - 1] == depthStack[depthSize - 2]) {
                mergeTop()
            }
        }

        fun getRoot(): PathComponent? {
            if (componentStack.isEmpty()) {
                return null
            }
            while (componentStack.size > 1) {
                mergeTop()
            }
            return componentStack[0]
        }

        private fun mergeTop() {
            depthSize--
            val secondComponent = componentStack.removeAt(componentStack.size - 1)
            val newDepth = depthStack[--depthSize] + 1
            val firstComponent = componentStack.removeAt(componentStack.size - 1)
            depthStack[depthSize++] = newDepth
            componentStack.add(PathNode(firstComponent, secondComponent))
        }
    }
}
