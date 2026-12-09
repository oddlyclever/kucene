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
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Zero-width degenerate [GeoPath] composed of line segments and endpoints on [planetModel].
 */
internal class GeoDegeneratePath : GeoBasePath {
    private val points = ArrayList<GeoPoint>()
    private lateinit var endPoints: ArrayList<SegmentEndpoint>
    private lateinit var segments: ArrayList<PathSegment>
    private lateinit var edgePoints: Array<GeoPoint>
    private var isDone = false

    /**
     * Construct a complete degenerate path from [pathPoints] on [planetModel].
     */
    constructor(planetModel: PlanetModel, pathPoints: Array<out GeoPoint>) : super(planetModel) {
        for (p in pathPoints) {
            points.add(p)
        }
        done()
    }

    /**
     * Construct an incremental degenerate path for use with [addPoint] and [done].
     */
    constructor(planetModel: PlanetModel) : super(planetModel)

    /**
     * Append a point at geodetic [lat] and [lon] (radians) before [done] is called.
     */
    fun addPoint(lat: Double, lon: Double) {
        check(!isDone) { "Can't call addPoint() if done() already called" }
        points.add(GeoPoint(planetModel, lat, lon))
    }

    /**
     * Finalize path segments and endpoint cutoff planes.
     */
    fun done() {
        check(!isDone) { "Can't call done() twice" }
        require(points.isNotEmpty()) { "Path must have at least one point" }
        isDone = true

        endPoints = ArrayList(points.size)
        segments = ArrayList(points.size)

        var lastPoint: GeoPoint? = null
        for (end in points) {
            if (lastPoint != null) {
                val normalizedConnectingPlane = Plane(lastPoint, end)
                segments.add(PathSegment(planetModel, lastPoint, end, normalizedConnectingPlane))
            }
            lastPoint = end
        }

        if (segments.isEmpty()) {
            val point = points[0]
            endPoints.add(SegmentEndpoint(planetModel, point))
            edgePoints = arrayOf(point)
            return
        }

        for (i in segments.indices) {
            val currentSegment = segments[i]
            if (i == 0) {
                endPoints.add(
                    SegmentEndpoint(
                        planetModel,
                        currentSegment.start,
                        currentSegment.startCutoffPlane,
                    ),
                )
                edgePoints = arrayOf(currentSegment.start)
                continue
            }
            endPoints.add(
                SegmentEndpoint(
                    planetModel,
                    currentSegment.start,
                    segments[i - 1].endCutoffPlane,
                    currentSegment.startCutoffPlane,
                ),
            )
        }
        val lastSegment = segments[segments.size - 1]
        endPoints.add(SegmentEndpoint(planetModel, lastSegment.end, lastSegment.endCutoffPlane))
    }

    override fun computePathCenterDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        var closestDistance = Double.POSITIVE_INFINITY
        for (segment in segments) {
            val segmentDistance = segment.pathCenterDistance(distanceStyle, x, y, z)
            if (segmentDistance < closestDistance) {
                closestDistance = segmentDistance
            }
        }
        for (endpoint in endPoints) {
            val endpointDistance = endpoint.pathCenterDistance(distanceStyle, x, y, z)
            if (endpointDistance < closestDistance) {
                closestDistance = endpointDistance
            }
        }
        return closestDistance
    }

    override fun computeNearestDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        var currentDistance = 0.0
        var minPathCenterDistance = Double.POSITIVE_INFINITY
        var bestDistance = Double.POSITIVE_INFINITY
        var segmentIndex = 0

        for (endpoint in endPoints) {
            val endpointPathCenterDistance = endpoint.pathCenterDistance(distanceStyle, x, y, z)
            if (endpointPathCenterDistance < minPathCenterDistance) {
                minPathCenterDistance = endpointPathCenterDistance
                bestDistance = currentDistance
            }
            if (segmentIndex < segments.size) {
                val segment = segments[segmentIndex++]
                val segmentPathCenterDistance = segment.pathCenterDistance(distanceStyle, x, y, z)
                if (segmentPathCenterDistance < minPathCenterDistance) {
                    minPathCenterDistance = segmentPathCenterDistance
                    bestDistance =
                        distanceStyle.aggregateDistances(
                            currentDistance,
                            segment.nearestPathDistance(distanceStyle, x, y, z),
                        )
                }
                currentDistance =
                    distanceStyle.aggregateDistances(
                        currentDistance,
                        segment.fullPathDistance(distanceStyle),
                    )
            }
        }
        return distanceStyle.fromAggregationForm(bestDistance)
    }

    override fun distance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        var currentDistance = 0.0
        for (segment in segments) {
            val dist = segment.pathDistance(distanceStyle, x, y, z)
            if (dist != Double.POSITIVE_INFINITY) {
                return distanceStyle.fromAggregationForm(
                    distanceStyle.aggregateDistances(currentDistance, dist),
                )
            }
            currentDistance =
                distanceStyle.aggregateDistances(
                    currentDistance,
                    segment.fullPathDistance(distanceStyle),
                )
        }

        var segmentIndex = 0
        currentDistance = 0.0
        for (endpoint in endPoints) {
            val dist = endpoint.pathDistance(distanceStyle, x, y, z)
            if (dist != Double.POSITIVE_INFINITY) {
                return distanceStyle.fromAggregationForm(
                    distanceStyle.aggregateDistances(currentDistance, dist),
                )
            }
            if (segmentIndex < segments.size) {
                currentDistance =
                    distanceStyle.aggregateDistances(
                        currentDistance,
                        segments[segmentIndex++].fullPathDistance(distanceStyle),
                    )
            }
        }

        return Double.POSITIVE_INFINITY
    }

    override fun deltaDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double = 0.0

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
        var minDistance = Double.POSITIVE_INFINITY
        for (endpoint in endPoints) {
            val newDistance = endpoint.outsideDistance(distanceStyle, x, y, z)
            if (newDistance < minDistance) {
                minDistance = newDistance
            }
        }
        for (segment in segments) {
            val newDistance = segment.outsideDistance(distanceStyle, x, y, z)
            if (newDistance < minDistance) {
                minDistance = newDistance
            }
        }
        return distanceStyle.fromAggregationForm(minDistance)
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean {
        for (pathPoint in endPoints) {
            if (pathPoint.isWithin(x, y, z)) {
                return true
            }
        }
        for (pathSegment in segments) {
            if (pathSegment.isWithin(x, y, z)) {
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
        if (endPoints.size == 1) {
            return endPoints[0].intersects(plane, notablePoints, bounds)
        }
        for (pathSegment in segments) {
            if (pathSegment.intersects(plane, notablePoints, bounds)) {
                return true
            }
        }
        return false
    }

    override fun intersects(geoShape: GeoShape): Boolean {
        if (endPoints.size == 1) {
            return endPoints[0].intersects(geoShape)
        }
        for (pathSegment in segments) {
            if (pathSegment.intersects(geoShape)) {
                return true
            }
        }
        return false
    }

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        for (pathSegment in segments) {
            pathSegment.getBounds(bounds)
        }
        if (endPoints.size == 1) {
            endPoints[0].getBounds(bounds)
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GeoDegeneratePath) return false
        if (!super.equals(other)) return false
        return points == other.points
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + points.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writePointArray(output, points)
    }

    override fun toString(): String =
        "GeoDegeneratePath: {planetmodel=$planetModel, points={$points}}"

    private class SegmentEndpoint : GeoBaseBounds {
        val point: GeoPoint
        val cutoffPlanes: Array<Membership>

        constructor(planetModel: PlanetModel, point: GeoPoint) : super(planetModel) {
            this.point = point
            this.cutoffPlanes = NO_MEMBERSHIP
        }

        constructor(
            planetModel: PlanetModel,
            point: GeoPoint,
            cutoffPlane: SidedPlane,
        ) : super(planetModel) {
            this.point = point
            this.cutoffPlanes = arrayOf(SidedPlane(cutoffPlane))
        }

        constructor(
            planetModel: PlanetModel,
            point: GeoPoint,
            cutoffPlane1: SidedPlane,
            cutoffPlane2: SidedPlane,
        ) : super(planetModel) {
            this.point = point
            this.cutoffPlanes = arrayOf(SidedPlane(cutoffPlane1), SidedPlane(cutoffPlane2))
        }

        override fun isWithin(x: Double, y: Double, z: Double): Boolean = point.isIdentical(x, y, z)

        fun isWithinSection(x: Double, y: Double, z: Double): Boolean {
            for (m in cutoffPlanes) {
                if (!m.isWithin(x, y, z)) {
                    return false
                }
            }
            return true
        }

        fun pathDistance(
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

        fun pathCenterDistance(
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

        fun outsideDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double = distanceStyle.toAggregationForm(distanceStyle.computeDistance(point, x, y, z))

        fun intersects(
            p: Plane,
            notablePoints: Array<GeoPoint>,
            bounds: Array<out Membership>,
        ): Boolean {
            if (!p.evaluateIsZero(point)) {
                return false
            }
            for (m in bounds) {
                if (!m.isWithin(point)) {
                    return false
                }
            }
            return true
        }

        fun intersects(geoShape: GeoShape): Boolean = geoShape.isWithin(point)

        override fun getBounds(bounds: Bounds) {
            bounds.addPoint(point)
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SegmentEndpoint) return false
            return point == other.point
        }

        override fun hashCode(): Int = point.hashCode()

        override fun toString(): String = "SegmentEndpoint: $point"

        companion object {
            val NO_MEMBERSHIP: Array<Membership> = emptyArray()
        }
    }

    private class PathSegment(
        planetModel: PlanetModel,
        val start: GeoPoint,
        val end: GeoPoint,
        val normalizedConnectingPlane: Plane,
    ) : GeoBaseBounds(planetModel) {
        @Volatile
        private var fullDistanceCache: Map<DistanceStyle, Double> = emptyMap()

        val startCutoffPlane: SidedPlane = SidedPlane(end, normalizedConnectingPlane, start)
        val endCutoffPlane: SidedPlane = SidedPlane(start, normalizedConnectingPlane, end)
        val connectingPlanePoints: Array<GeoPoint> = arrayOf(start, end)

        fun fullPathDistance(distanceStyle: DistanceStyle): Double {
            fullDistanceCache[distanceStyle]?.let { return it }
            val dist =
                distanceStyle.toAggregationForm(
                    distanceStyle.computeDistance(start, end.x, end.y, end.z),
                )
            val updated = HashMap(fullDistanceCache)
            updated[distanceStyle] = dist
            fullDistanceCache = updated
            return dist
        }

        override fun isWithin(x: Double, y: Double, z: Double): Boolean =
            startCutoffPlane.isWithin(x, y, z) &&
                endCutoffPlane.isWithin(x, y, z) &&
                normalizedConnectingPlane.evaluateIsZero(x, y, z)

        fun isWithinSection(x: Double, y: Double, z: Double): Boolean =
            startCutoffPlane.isWithin(x, y, z) && endCutoffPlane.isWithin(x, y, z)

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

        fun pathCenterDistance(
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

        fun nearestPathDistance(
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

        fun pathDistance(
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

        fun outsideDistance(
            distanceStyle: DistanceStyle,
            x: Double,
            y: Double,
            z: Double,
        ): Double {
            val distance =
                distanceStyle.computeDistance(
                    planetModel,
                    normalizedConnectingPlane,
                    x,
                    y,
                    z,
                    startCutoffPlane,
                    endCutoffPlane,
                )
            val startDistance = distanceStyle.computeDistance(start, x, y, z)
            val endDistance = distanceStyle.computeDistance(end, x, y, z)
            return min(min(startDistance, endDistance), distance)
        }

        fun intersects(
            p: Plane,
            notablePoints: Array<GeoPoint>,
            bounds: Array<out Membership>,
        ): Boolean =
            normalizedConnectingPlane.intersects(
                planetModel,
                p,
                connectingPlanePoints,
                notablePoints,
                bounds,
                startCutoffPlane,
                endCutoffPlane,
            )

        fun intersects(geoShape: GeoShape): Boolean =
            geoShape.intersects(
                normalizedConnectingPlane,
                connectingPlanePoints,
                startCutoffPlane,
                endCutoffPlane,
            )

        override fun getBounds(bounds: Bounds) {
            super.getBounds(bounds)
            bounds
                .addPoint(start)
                .addPoint(end)
                .addPlane(planetModel, normalizedConnectingPlane, startCutoffPlane, endCutoffPlane)
        }

        override fun toString(): String = "PathSegment: $start to $end"
    }
}
