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

/**
 * Concave (complement-of-convex-exterior) [GeoPolygon] with extent larger than `PI`, optionally
 * excluding internal [holes] and marking internal triangulation edges.
 */
internal class GeoConcavePolygon : GeoBasePolygon {
    protected val points: MutableList<GeoPoint>
    protected val isInternalEdges: InternalEdgeSet
    protected val holes: List<GeoPolygon>?

    protected lateinit var edges: Array<SidedPlane>
    protected lateinit var startBounds: Array<SidedPlane>
    protected lateinit var endBounds: Array<SidedPlane>
    protected lateinit var invertedEdges: Array<SidedPlane>
    protected lateinit var notableEdgePoints: Array<Array<GeoPoint>>
    private lateinit var edgePoints: Array<GeoPoint>
    protected var isDone: Boolean = false

    protected lateinit var prevBrotherMap: MutableMap<SidedPlane, SidedPlane>
    protected lateinit var nextBrotherMap: MutableMap<SidedPlane, SidedPlane>

    /**
     * Create a concave polygon from [pointList] on [planetModel].
     */
    constructor(planetModel: PlanetModel, pointList: List<GeoPoint>) :
        this(planetModel, pointList, null)

    /**
     * Create a concave polygon from [pointList] and optional [holes] on [planetModel].
     */
    constructor(
        planetModel: PlanetModel,
        pointList: List<GeoPoint>,
        holes: List<GeoPolygon>?,
    ) : super(planetModel) {
        this.points = pointList.toMutableList()
        this.holes = if (holes != null && holes.isEmpty()) null else holes
        this.isInternalEdges = InternalEdgeSet()
        done(false)
    }

    /**
     * Create a concave polygon from [pointList] with [internalEdgeFlags] and [returnEdgeInternal].
     */
    constructor(
        planetModel: PlanetModel,
        pointList: List<GeoPoint>,
        internalEdgeFlags: InternalEdgeSet,
        returnEdgeInternal: Boolean,
    ) : this(planetModel, pointList, null, internalEdgeFlags, returnEdgeInternal)

    /**
     * Create a concave polygon from [pointList], optional [holes], [internalEdgeFlags], and
     * [returnEdgeInternal].
     */
    constructor(
        planetModel: PlanetModel,
        pointList: List<GeoPoint>,
        holes: List<GeoPolygon>?,
        internalEdgeFlags: InternalEdgeSet,
        returnEdgeInternal: Boolean,
    ) : super(planetModel) {
        this.points = pointList.toMutableList()
        this.holes = if (holes != null && holes.isEmpty()) null else holes
        this.isInternalEdges = internalEdgeFlags
        done(returnEdgeInternal)
    }

    /**
     * Start an incremental concave polygon at `(startLatitude, startLongitude)`.
     */
    constructor(
        planetModel: PlanetModel,
        startLatitude: Double,
        startLongitude: Double,
    ) : this(planetModel, startLatitude, startLongitude, null)

    /**
     * Start an incremental concave polygon at `(startLatitude, startLongitude)` with [holes].
     */
    constructor(
        planetModel: PlanetModel,
        startLatitude: Double,
        startLongitude: Double,
        holes: List<GeoPolygon>?,
    ) : super(planetModel) {
        this.points = ArrayList()
        this.holes = if (holes != null && holes.isEmpty()) null else holes
        this.isInternalEdges = InternalEdgeSet()
        points.add(GeoPoint(planetModel, startLatitude, startLongitude))
    }

    /**
     * Append a vertex at geodetic `(latitude, longitude)`, marking [isInternalEdge] if internal.
     */
    fun addPoint(latitude: Double, longitude: Double, isInternalEdge: Boolean) {
        check(!isDone) { "Can't call addPoint() if done() already called" }
        if (isInternalEdge) {
            isInternalEdges.set(points.size - 1)
        }
        points.add(GeoPoint(planetModel, latitude, longitude))
    }

    /**
     * Close the polygon ring; [isInternalReturnEdge] marks whether the closing edge is internal.
     */
    fun done(isInternalReturnEdge: Boolean) {
        check(!isDone) { "Can't call done() more than once" }
        require(points.size >= 3) { "Polygon needs at least three points." }

        if (isInternalReturnEdge) {
            isInternalEdges.set(points.size - 1)
        }
        isDone = true

        val n = points.size
        val builtEdges = ArrayList<SidedPlane>(n)
        val builtStartBounds = ArrayList<SidedPlane>(n)
        val builtEndBounds = ArrayList<SidedPlane>(n)
        val builtInverted = ArrayList<SidedPlane>(n)
        val builtNotablePoints = ArrayList<Array<GeoPoint>>(n)

        for (i in 0 until n) {
            val start = points[i]
            val end = points[legalIndex(i + 1)]
            val planeToFind = Plane(start, end)
            var endPointIndex = -1
            for (j in 0 until n) {
                val index = legalIndex(j + i + 2)
                if (!planeToFind.evaluateIsZero(points[index])) {
                    endPointIndex = index
                    break
                }
            }
            require(endPointIndex != -1) { "Polygon points are all coplanar" }
            val check = points[endPointIndex]
            val sp = SidedPlane(check, false, start, end)
            builtEdges.add(sp)
            builtStartBounds.add(SidedPlane.constructSidedPlaneFromOnePoint(end, sp, start))
            builtEndBounds.add(SidedPlane.constructSidedPlaneFromOnePoint(start, sp, end))
            builtInverted.add(SidedPlane(sp))
            builtNotablePoints.add(arrayOf(start, end))
        }

        edges = builtEdges.toTypedArray()
        startBounds = builtStartBounds.toTypedArray()
        endBounds = builtEndBounds.toTypedArray()
        invertedEdges = builtInverted.toTypedArray()
        notableEdgePoints = builtNotablePoints.toTypedArray()

        prevBrotherMap = HashMap(edges.size)
        nextBrotherMap = HashMap(edges.size)
        for (edgeIndex in edges.indices) {
            val invertedEdge = invertedEdges[edgeIndex]
            var bound1Index = legalIndex(edgeIndex + 1)
            while (invertedEdges[bound1Index].isNumericallyIdentical(invertedEdge)) {
                require(bound1Index != edgeIndex) {
                    "Constructed planes are all coplanar: $points"
                }
                bound1Index = legalIndex(bound1Index + 1)
            }
            var bound2Index = legalIndex(edgeIndex - 1)
            while (invertedEdges[bound2Index].isNumericallyIdentical(invertedEdge)) {
                require(bound2Index != edgeIndex) {
                    "Constructed planes are all coplanar: $points"
                }
                bound2Index = legalIndex(bound2Index - 1)
            }
            var startingIndex = bound2Index
            while (true) {
                startingIndex = legalIndex(startingIndex + 1)
                if (startingIndex == bound1Index) {
                    break
                }
                val interiorPoint = points[startingIndex]
                require(
                    invertedEdges[bound1Index].isWithin(interiorPoint) &&
                        invertedEdges[bound2Index].isWithin(interiorPoint),
                ) {
                    "Concave polygon has a side that is more than 180 degrees"
                }
            }
            nextBrotherMap[invertedEdge] = invertedEdges[bound1Index]
            prevBrotherMap[invertedEdge] = invertedEdges[bound2Index]
        }

        var edgePointCount = 1
        if (holes != null) {
            for (hole in holes) {
                edgePointCount += hole.getEdgePoints().size
            }
        }
        val ep = ArrayList<GeoPoint>(edgePointCount)
        ep.add(points[0])
        if (holes != null) {
            for (hole in holes) {
                for (p in hole.getEdgePoints()) {
                    ep.add(p)
                }
            }
        }
        edgePoints = ep.toTypedArray()

        require(!isWithinHoles(points[0])) {
            "Polygon edge intersects a polygon hole; not allowed"
        }
    }

    protected fun isWithinHoles(point: GeoPoint): Boolean {
        if (holes != null) {
            for (hole in holes) {
                if (!hole.isWithin(point)) {
                    return true
                }
            }
        }
        return false
    }

    protected fun legalIndex(index: Int): Int {
        var idx = index
        while (idx >= points.size) {
            idx -= points.size
        }
        while (idx < 0) {
            idx += points.size
        }
        return idx
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean {
        if (!localIsWithin(x, y, z)) {
            return false
        }
        if (holes != null) {
            for (polygon in holes) {
                if (!polygon.isWithin(x, y, z)) {
                    return false
                }
            }
        }
        return true
    }

    protected fun localIsWithin(v: Vector): Boolean = localIsWithin(v.x, v.y, v.z)

    protected fun localIsWithin(x: Double, y: Double, z: Double): Boolean {
        for (edge in edges) {
            if (edge.isWithin(x, y, z)) {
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
        for (edgeIndex in edges.indices) {
            val invertedEdge = invertedEdges[edgeIndex]
            val pts = notableEdgePoints[edgeIndex]
            if (!isInternalEdges.get(edgeIndex)) {
                if (invertedEdge.intersects(
                        planetModel,
                        plane,
                        notablePoints,
                        pts,
                        bounds,
                        startBounds[edgeIndex],
                        endBounds[edgeIndex],
                    )
                ) {
                    return true
                }
            }
        }
        if (holes != null) {
            for (hole in holes) {
                if (hole.intersects(plane, notablePoints, *bounds)) {
                    return true
                }
            }
        }
        return false
    }

    override fun intersects(geoShape: GeoShape): Boolean {
        for (edgeIndex in edges.indices) {
            val edge = edges[edgeIndex]
            val pts = notableEdgePoints[edgeIndex]
            if (!isInternalEdges.get(edgeIndex)) {
                if (geoShape.intersects(edge, pts, startBounds[edgeIndex], endBounds[edgeIndex])) {
                    return true
                }
            }
        }
        if (holes != null) {
            for (hole in holes) {
                if (hole.intersects(geoShape)) {
                    return true
                }
            }
        }
        return false
    }

    override fun getBounds(bounds: Bounds) {
        if (localIsWithin(planetModel.NORTH_POLE)) {
            bounds.noTopLatitudeBound().noLongitudeBound().addPoint(planetModel.NORTH_POLE)
        }
        if (localIsWithin(planetModel.SOUTH_POLE)) {
            bounds.noBottomLatitudeBound().noLongitudeBound().addPoint(planetModel.SOUTH_POLE)
        }
        if (localIsWithin(planetModel.MIN_X_POLE)) {
            bounds.addPoint(planetModel.MIN_X_POLE)
        }
        if (localIsWithin(planetModel.MAX_X_POLE)) {
            bounds.addPoint(planetModel.MAX_X_POLE)
        }
        if (localIsWithin(planetModel.MIN_Y_POLE)) {
            bounds.addPoint(planetModel.MIN_Y_POLE)
        }
        if (localIsWithin(planetModel.MAX_Y_POLE)) {
            bounds.addPoint(planetModel.MAX_Y_POLE)
        }

        bounds.isWide()

        for (point in points) {
            bounds.addPoint(point)
        }

        for (edgeIndex in edges.indices) {
            val edge = edges[edgeIndex]
            bounds.addPlane(planetModel, edge, startBounds[edgeIndex], endBounds[edgeIndex])
        }
        for (invertedEdge in invertedEdges) {
            val nextEdge = nextBrotherMap[invertedEdge]!!
            bounds.addIntersection(
                planetModel,
                invertedEdge,
                nextEdge,
                prevBrotherMap[invertedEdge]!!,
                nextBrotherMap[nextEdge]!!,
            )
        }
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        var minimumDistance = Double.POSITIVE_INFINITY
        for (edgePoint in points) {
            val newDist = distanceStyle.computeDistance(edgePoint, x, y, z)
            if (newDist < minimumDistance) {
                minimumDistance = newDist
            }
        }
        for (edgeIndex in edges.indices) {
            val edgePlane = edges[edgeIndex]
            val newDist =
                distanceStyle.computeDistance(
                    planetModel,
                    edgePlane,
                    x,
                    y,
                    z,
                    startBounds[edgeIndex],
                    endBounds[edgeIndex],
                )
            if (newDist < minimumDistance) {
                minimumDistance = newDist
            }
        }
        if (holes != null) {
            for (hole in holes) {
                val holeDistance = hole.computeOutsideDistance(distanceStyle, x, y, z)
                if (holeDistance != 0.0 && holeDistance < minimumDistance) {
                    minimumDistance = holeDistance
                }
            }
        }
        return minimumDistance
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GeoConcavePolygon) return false
        if (!super.equals(other)) return false
        if (other.isInternalEdges != isInternalEdges) return false
        if (other.holes != null || holes != null) {
            if (other.holes == null || holes == null) return false
            if (other.holes != holes) return false
        }
        return other.points == points
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + points.hashCode()
        if (holes != null) {
            result = 31 * result + holes.hashCode()
        }
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writePointArray(output, points)
        SerializableObject.writePolygonArray(output, holes)
        SerializableObject.writeBitSet(output, isInternalEdges)
    }

    override fun toString(): String =
        "GeoConcavePolygon: {planetmodel=$planetModel, points=$points, internalEdges=$isInternalEdges" +
            (if (holes == null) "" else ", holes=$holes") + "}"
}
