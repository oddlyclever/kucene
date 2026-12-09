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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Spatial tree-backed [GeoPolygon] designed for polygons with large edge counts and arbitrary
 * nested holes. Uses XYZ interval trees and dual-plane ray-crossing traversal.
 */
internal class GeoComplexPolygon(
    planetModel: PlanetModel,
    private val pointsList: List<List<GeoPoint>>,
    private val testPoint1: GeoPoint,
    private val testPoint1InSet: Boolean,
) : GeoBasePolygon(planetModel) {
    private val xTree: Tree
    private val yTree: Tree
    private val zTree: Tree

    private val testPoint1FixedYPlane: Plane
    private val testPoint1FixedYAbovePlane: Plane?
    private val testPoint1FixedYBelowPlane: Plane?
    private val testPoint1FixedXPlane: Plane
    private val testPoint1FixedXAbovePlane: Plane?
    private val testPoint1FixedXBelowPlane: Plane?
    private val testPoint1FixedZPlane: Plane
    private val testPoint1FixedZAbovePlane: Plane?
    private val testPoint1FixedZBelowPlane: Plane?

    private val edgePoints: Array<GeoPoint>
    private val shapeStartEdges: Array<Edge>

    init {
        val ep = ArrayList<GeoPoint>(pointsList.size)
        val starts = ArrayList<Edge>(pointsList.size)
        val allEdges = ArrayList<Edge>()

        for (shapePoints in pointsList) {
            allEdges.ensureCapacity(allEdges.size + shapePoints.size)
            var lastGeoPoint = shapePoints[shapePoints.size - 1]
            ep.add(lastGeoPoint)
            var lastEdge: Edge? = null
            var firstEdge: Edge? = null
            for (thisGeoPoint in shapePoints) {
                val edge = Edge(planetModel, lastGeoPoint, thisGeoPoint)
                require(!edge.isWithin(testPoint1.x, testPoint1.y, testPoint1.z)) {
                    "Test point is on polygon edge: not allowed"
                }
                allEdges.add(edge)
                if (firstEdge == null) {
                    firstEdge = edge
                }
                if (lastEdge != null) {
                    lastEdge.next = edge
                }
                lastEdge = edge
                lastGeoPoint = thisGeoPoint
            }
            lastEdge!!.next = firstEdge
            starts.add(firstEdge!!)
        }

        this.edgePoints = ep.toTypedArray()
        this.shapeStartEdges = starts.toTypedArray()

        xTree = XTree(allEdges)
        yTree = YTree(allEdges)
        zTree = ZTree(allEdges)

        this.testPoint1FixedYPlane = Plane(0.0, 1.0, 0.0, -testPoint1.y)
        this.testPoint1FixedXPlane = Plane(1.0, 0.0, 0.0, -testPoint1.x)
        this.testPoint1FixedZPlane = Plane(0.0, 0.0, 1.0, -testPoint1.z)

        this.testPoint1FixedYAbovePlane =
            boundPlane(
                testPoint1FixedYPlane,
                true,
                planetModel.getMinimumYValue(),
                planetModel.getMaximumYValue(),
            )
        this.testPoint1FixedYBelowPlane =
            boundPlane(
                testPoint1FixedYPlane,
                false,
                planetModel.getMinimumYValue(),
                planetModel.getMaximumYValue(),
            )
        this.testPoint1FixedXAbovePlane =
            boundPlane(
                testPoint1FixedXPlane,
                true,
                planetModel.getMinimumXValue(),
                planetModel.getMaximumXValue(),
            )
        this.testPoint1FixedXBelowPlane =
            boundPlane(
                testPoint1FixedXPlane,
                false,
                planetModel.getMinimumXValue(),
                planetModel.getMaximumXValue(),
            )
        this.testPoint1FixedZAbovePlane =
            boundPlane(
                testPoint1FixedZPlane,
                true,
                planetModel.getMinimumZValue(),
                planetModel.getMaximumZValue(),
            )
        this.testPoint1FixedZBelowPlane =
            boundPlane(
                testPoint1FixedZPlane,
                false,
                planetModel.getMinimumZValue(),
                planetModel.getMaximumZValue(),
            )
    }

    private fun boundPlane(
        basePlane: Plane,
        above: Boolean,
        minVal: Double,
        maxVal: Double,
    ): Plane? {
        val candidate = Plane(basePlane, above)
        if (-candidate.D - maxVal > NEAR_EDGE_CUTOFF || minVal + candidate.D > NEAR_EDGE_CUTOFF) {
            return null
        }
        return candidate
    }

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        isInSet(
            x,
            y,
            z,
            testPoint1,
            testPoint1InSet,
            testPoint1FixedXPlane,
            testPoint1FixedXAbovePlane,
            testPoint1FixedXBelowPlane,
            testPoint1FixedYPlane,
            testPoint1FixedYAbovePlane,
            testPoint1FixedYBelowPlane,
            testPoint1FixedZPlane,
            testPoint1FixedZAbovePlane,
            testPoint1FixedZBelowPlane,
        )

    private fun evaluateSinglePlane(
        testPoint: GeoPoint,
        testPointInSet: Boolean,
        fixedPlane: Plane,
        abovePlane: Plane,
        belowPlane: Plane,
        tree: Tree,
        treeKey: Double,
        x: Double,
        y: Double,
        z: Double,
    ): Boolean {
        val crossingEdgeIterator =
            createLinearCrossingEdgeIterator(testPoint, fixedPlane, abovePlane, belowPlane, x, y, z)
        tree.traverse(crossingEdgeIterator, treeKey)
        return crossingEdgeIterator.isOnEdge() ||
            if ((crossingEdgeIterator.getCrossingCount() and 1) == 0) testPointInSet else !testPointInSet
    }

    private fun addDualStrategies(
        strategies: MutableList<TraversalStrategy>,
        firstAbove: Plane?,
        firstBelow: Plane?,
        firstInvSq: Double,
        secondAbove: Plane?,
        secondBelow: Plane?,
        secondInvSq: Double,
        firstLegPlane: Plane,
        firstLegAbove: Plane?,
        firstLegBelow: Plane?,
        firstLegValue: Double,
        firstLegTree: Tree,
        secondLegPlane: Plane,
        secondLegAbove: Plane?,
        secondLegBelow: Plane?,
        secondLegValue: Double,
        secondLegTree: Tree,
        distanceFn: (GeoPoint) -> Double,
    ) {
        if (firstAbove == null || firstBelow == null || secondAbove == null || secondBelow == null) {
            return
        }
        val checkAbove =
            4.0 *
                (firstAbove.D * firstAbove.D * firstInvSq +
                    secondAbove.D * secondAbove.D * secondInvSq -
                    1.0)
        val checkBelow =
            4.0 *
                (firstBelow.D * firstBelow.D * firstInvSq +
                    secondBelow.D * secondBelow.D * secondInvSq -
                    1.0)
        if (checkAbove < Vector.MINIMUM_RESOLUTION_SQUARED &&
            checkBelow < Vector.MINIMUM_RESOLUTION_SQUARED
        ) {
            val intersections = secondLegPlane.findIntersections(planetModel, firstLegPlane) ?: return
            for (p in intersections) {
                strategies.add(
                    TraversalStrategy(
                        distanceFn(p),
                        firstLegValue,
                        secondLegValue,
                        firstLegPlane,
                        firstLegAbove!!,
                        firstLegBelow!!,
                        secondLegPlane,
                        secondLegAbove!!,
                        secondLegBelow!!,
                        firstLegTree,
                        secondLegTree,
                        p,
                    ),
                )
            }
        }
    }

    private fun isInSet(
        x: Double,
        y: Double,
        z: Double,
        testPoint: GeoPoint,
        testPointInSet: Boolean,
        testPointFixedXPlane: Plane,
        testPointFixedXAbovePlane: Plane?,
        testPointFixedXBelowPlane: Plane?,
        testPointFixedYPlane: Plane,
        testPointFixedYAbovePlane: Plane?,
        testPointFixedYBelowPlane: Plane?,
        testPointFixedZPlane: Plane,
        testPointFixedZAbovePlane: Plane?,
        testPointFixedZBelowPlane: Plane?,
    ): Boolean {
        if (testPoint.isNumericallyIdentical(x, y, z)) {
            return testPointInSet
        }

        if (testPointFixedYAbovePlane != null &&
            testPointFixedYBelowPlane != null &&
            testPointFixedYPlane.evaluateIsZero(x, y, z)
        ) {
            return evaluateSinglePlane(
                testPoint,
                testPointInSet,
                testPointFixedYPlane,
                testPointFixedYAbovePlane,
                testPointFixedYBelowPlane,
                yTree,
                testPoint.y,
                x,
                y,
                z,
            )
        } else if (testPointFixedXAbovePlane != null &&
            testPointFixedXBelowPlane != null &&
            testPointFixedXPlane.evaluateIsZero(x, y, z)
        ) {
            return evaluateSinglePlane(
                testPoint,
                testPointInSet,
                testPointFixedXPlane,
                testPointFixedXAbovePlane,
                testPointFixedXBelowPlane,
                xTree,
                testPoint.x,
                x,
                y,
                z,
            )
        } else if (testPointFixedZAbovePlane != null &&
            testPointFixedZBelowPlane != null &&
            testPointFixedZPlane.evaluateIsZero(x, y, z)
        ) {
            return evaluateSinglePlane(
                testPoint,
                testPointInSet,
                testPointFixedZPlane,
                testPointFixedZAbovePlane,
                testPointFixedZBelowPlane,
                zTree,
                testPoint.z,
                x,
                y,
                z,
            )
        }

        val travelPlaneFixedX = Plane(1.0, 0.0, 0.0, -x)
        val travelPlaneFixedY = Plane(0.0, 1.0, 0.0, -y)
        val travelPlaneFixedZ = Plane(0.0, 0.0, 1.0, -z)

        val fixedYAbovePlane =
            boundPlane(
                travelPlaneFixedY,
                true,
                planetModel.getMinimumYValue(),
                planetModel.getMaximumYValue(),
            )
        val fixedYBelowPlane =
            boundPlane(
                travelPlaneFixedY,
                false,
                planetModel.getMinimumYValue(),
                planetModel.getMaximumYValue(),
            )
        val fixedXAbovePlane =
            boundPlane(
                travelPlaneFixedX,
                true,
                planetModel.getMinimumXValue(),
                planetModel.getMaximumXValue(),
            )
        val fixedXBelowPlane =
            boundPlane(
                travelPlaneFixedX,
                false,
                planetModel.getMinimumXValue(),
                planetModel.getMaximumXValue(),
            )
        val fixedZAbovePlane =
            boundPlane(
                travelPlaneFixedZ,
                true,
                planetModel.getMinimumZValue(),
                planetModel.getMaximumZValue(),
            )
        val fixedZBelowPlane =
            boundPlane(
                travelPlaneFixedZ,
                false,
                planetModel.getMinimumZValue(),
                planetModel.getMaximumZValue(),
            )

        val traversalStrategies = ArrayList<TraversalStrategy>(12)

        addDualStrategies(
            traversalStrategies,
            fixedXAbovePlane,
            fixedXBelowPlane,
            planetModel.inverseXYScalingSquared,
            testPointFixedYAbovePlane,
            testPointFixedYBelowPlane,
            planetModel.inverseXYScalingSquared,
            testPointFixedYPlane,
            testPointFixedYAbovePlane,
            testPointFixedYBelowPlane,
            testPoint.y,
            yTree,
            travelPlaneFixedX,
            fixedXAbovePlane,
            fixedXBelowPlane,
            x,
            xTree,
        ) { p ->
            val d1 = testPoint.x - p.x
            val d2 = testPoint.z - p.z
            val d3 = y - p.y
            val d4 = z - p.z
            d1 * d1 + d2 * d2 + d3 * d3 + d4 * d4
        }

        addDualStrategies(
            traversalStrategies,
            fixedXAbovePlane,
            fixedXBelowPlane,
            planetModel.inverseXYScalingSquared,
            testPointFixedZAbovePlane,
            testPointFixedZBelowPlane,
            planetModel.inverseZScalingSquared,
            testPointFixedZPlane,
            testPointFixedZAbovePlane,
            testPointFixedZBelowPlane,
            testPoint.z,
            zTree,
            travelPlaneFixedX,
            fixedXAbovePlane,
            fixedXBelowPlane,
            x,
            xTree,
        ) { p ->
            val d1 = testPoint.x - p.x
            val d2 = testPoint.y - p.y
            val d3 = y - p.y
            val d4 = z - p.z
            d1 * d1 + d2 * d2 + d3 * d3 + d4 * d4
        }

        addDualStrategies(
            traversalStrategies,
            testPointFixedXAbovePlane,
            testPointFixedXBelowPlane,
            planetModel.inverseXYScalingSquared,
            fixedYAbovePlane,
            fixedYBelowPlane,
            planetModel.inverseXYScalingSquared,
            testPointFixedXPlane,
            testPointFixedXAbovePlane,
            testPointFixedXBelowPlane,
            testPoint.x,
            xTree,
            travelPlaneFixedY,
            fixedYAbovePlane,
            fixedYBelowPlane,
            y,
            yTree,
        ) { p ->
            val d1 = testPoint.y - p.y
            val d2 = testPoint.z - p.z
            val d3 = x - p.x
            val d4 = z - p.z
            d1 * d1 + d2 * d2 + d3 * d3 + d4 * d4
        }

        addDualStrategies(
            traversalStrategies,
            testPointFixedZAbovePlane,
            testPointFixedZBelowPlane,
            planetModel.inverseZScalingSquared,
            fixedYAbovePlane,
            fixedYBelowPlane,
            planetModel.inverseXYScalingSquared,
            testPointFixedZPlane,
            testPointFixedZAbovePlane,
            testPointFixedZBelowPlane,
            testPoint.z,
            zTree,
            travelPlaneFixedY,
            fixedYAbovePlane,
            fixedYBelowPlane,
            y,
            yTree,
        ) { p ->
            val d1 = testPoint.x - p.x
            val d2 = testPoint.y - p.y
            val d3 = x - p.x
            val d4 = z - p.z
            d1 * d1 + d2 * d2 + d3 * d3 + d4 * d4
        }

        addDualStrategies(
            traversalStrategies,
            testPointFixedXAbovePlane,
            testPointFixedXBelowPlane,
            planetModel.inverseXYScalingSquared,
            fixedZAbovePlane,
            fixedZBelowPlane,
            planetModel.inverseZScalingSquared,
            testPointFixedXPlane,
            testPointFixedXAbovePlane,
            testPointFixedXBelowPlane,
            testPoint.x,
            xTree,
            travelPlaneFixedZ,
            fixedZAbovePlane,
            fixedZBelowPlane,
            z,
            zTree,
        ) { p ->
            val d1 = testPoint.y - p.y
            val d2 = testPoint.z - p.z
            val d3 = y - p.y
            val d4 = x - p.x
            d1 * d1 + d2 * d2 + d3 * d3 + d4 * d4
        }

        addDualStrategies(
            traversalStrategies,
            testPointFixedYAbovePlane,
            testPointFixedYBelowPlane,
            planetModel.inverseXYScalingSquared,
            fixedZAbovePlane,
            fixedZBelowPlane,
            planetModel.inverseZScalingSquared,
            testPointFixedYPlane,
            testPointFixedYAbovePlane,
            testPointFixedYBelowPlane,
            testPoint.y,
            yTree,
            travelPlaneFixedZ,
            fixedZAbovePlane,
            fixedZBelowPlane,
            z,
            zTree,
        ) { p ->
            val d1 = testPoint.x - p.x
            val d2 = testPoint.z - p.z
            val d3 = y - p.y
            val d4 = x - p.x
            d1 * d1 + d2 * d2 + d3 * d3 + d4 * d4
        }

        traversalStrategies.sort()

        require(traversalStrategies.isNotEmpty()) {
            "No dual-plane travel strategies were found"
        }

        for (ts in traversalStrategies) {
            try {
                return ts.apply(testPoint, testPointInSet, x, y, z)
            } catch (_: IllegalArgumentException) {
                // Try next strategy
            }
        }

        throw IllegalArgumentException("Exhausted all traversal strategies")
    }

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean {
        val intersector = IntersectorEdgeIterator(plane, notablePoints, bounds)
        val xyzBounds = XYZBounds()
        plane.recordBounds(planetModel, xyzBounds, *bounds)
        for (point in notablePoints) {
            xyzBounds.addPoint(point)
        }
        return intersectsAlongSmallestTree(xyzBounds, intersector)
    }

    override fun intersects(geoShape: GeoShape): Boolean {
        val intersector = IntersectorShapeIterator(geoShape)
        val xyzBounds = XYZBounds()
        geoShape.getBounds(xyzBounds)
        return intersectsAlongSmallestTree(xyzBounds, intersector)
    }

    private fun intersectsAlongSmallestTree(
        xyzBounds: XYZBounds,
        intersector: EdgeIterator,
    ): Boolean {
        val maxX = xyzBounds.getMaximumX() ?: return false
        val minX = xyzBounds.getMinimumX() ?: return false
        val maxY = xyzBounds.getMaximumY() ?: return false
        val minY = xyzBounds.getMinimumY() ?: return false
        val maxZ = xyzBounds.getMaximumZ() ?: return false
        val minZ = xyzBounds.getMinimumZ() ?: return false

        val xDelta = maxX - minX
        val yDelta = maxY - minY
        val zDelta = maxZ - minZ
        return when {
            xDelta <= yDelta && xDelta <= zDelta -> !xTree.traverse(intersector, minX, maxX)
            yDelta <= xDelta && yDelta <= zDelta -> !yTree.traverse(intersector, minY, maxY)
            else -> !zTree.traverse(intersector, minZ, maxZ)
        }
    }

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        for (startEdge in shapeStartEdges) {
            var currentEdge = startEdge
            while (true) {
                bounds.addPoint(currentEdge.startPoint)
                bounds.addPlane(
                    planetModel,
                    currentEdge.plane,
                    currentEdge.startPlane,
                    currentEdge.endPlane,
                )
                currentEdge = currentEdge.next!!
                if (currentEdge === startEdge) {
                    break
                }
            }
        }
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        var minimumDistance = Double.POSITIVE_INFINITY
        for (shapeStartEdge in shapeStartEdges) {
            var shapeEdge = shapeStartEdge
            while (true) {
                val newDist = distanceStyle.computeDistance(shapeEdge.startPoint, x, y, z)
                if (newDist < minimumDistance) {
                    minimumDistance = newDist
                }
                val newPlaneDist =
                    distanceStyle.computeDistance(
                        planetModel,
                        shapeEdge.plane,
                        x,
                        y,
                        z,
                        shapeEdge.startPlane,
                        shapeEdge.endPlane,
                    )
                if (newPlaneDist < minimumDistance) {
                    minimumDistance = newPlaneDist
                }
                shapeEdge = shapeEdge.next!!
                if (shapeEdge === shapeStartEdge) {
                    break
                }
            }
        }
        return minimumDistance
    }

    private fun createLinearCrossingEdgeIterator(
        testPoint: GeoPoint,
        plane: Plane,
        abovePlane: Plane,
        belowPlane: Plane,
        thePointX: Double,
        thePointY: Double,
        thePointZ: Double,
    ): CountingEdgeIterator =
        try {
            SectorLinearCrossingEdgeIterator(
                testPoint,
                plane,
                abovePlane,
                belowPlane,
                thePointX,
                thePointY,
                thePointZ,
            )
        } catch (_: IllegalArgumentException) {
            FullLinearCrossingEdgeIterator(
                testPoint,
                plane,
                abovePlane,
                belowPlane,
                thePointX,
                thePointY,
                thePointZ,
            )
        }

    private class Edge(
        pm: PlanetModel,
        val startPoint: GeoPoint,
        val endPoint: GeoPoint,
    ) {
        val notablePoints: Array<GeoPoint> = arrayOf(startPoint, endPoint)
        val plane: Plane = Plane(startPoint, endPoint)
        val startPlane: SidedPlane = SidedPlane(endPoint, plane, startPoint)
        val endPlane: SidedPlane = SidedPlane(startPoint, plane, endPoint)
        val backingPlane: SidedPlane
        val planeBounds: XYZBounds
        var next: Edge? = null

        init {
            val interpolationPoint = plane.interpolate(pm, startPoint, endPoint, halfProportions)[0]
            backingPlane = SidedPlane(interpolationPoint, interpolationPoint, 0.0)
            planeBounds = XYZBounds()
            planeBounds.addPoint(startPoint)
            planeBounds.addPoint(endPoint)
            planeBounds.addPlane(pm, plane, startPlane, endPlane, backingPlane)
        }

        fun isWithin(thePointX: Double, thePointY: Double, thePointZ: Double): Boolean =
            plane.evaluateIsZero(thePointX, thePointY, thePointZ) &&
                startPlane.isWithin(thePointX, thePointY, thePointZ) &&
                endPlane.isWithin(thePointX, thePointY, thePointZ) &&
                backingPlane.isWithin(thePointX, thePointY, thePointZ)
    }

    private inner class TraversalStrategy(
        private val traversalDistance: Double,
        private val firstLegValue: Double,
        private val secondLegValue: Double,
        private val firstLegPlane: Plane,
        private val firstLegAbovePlane: Plane,
        private val firstLegBelowPlane: Plane,
        private val secondLegPlane: Plane,
        private val secondLegAbovePlane: Plane,
        private val secondLegBelowPlane: Plane,
        private val firstLegTree: Tree,
        private val secondLegTree: Tree,
        private val intersectionPoint: GeoPoint,
    ) : Comparable<TraversalStrategy> {
        fun apply(
            testPoint: GeoPoint,
            testPointInSet: Boolean,
            x: Double,
            y: Double,
            z: Double,
        ): Boolean {
            try {
                val testPointEdgeIterator =
                    createLinearCrossingEdgeIterator(
                        testPoint,
                        firstLegPlane,
                        firstLegAbovePlane,
                        firstLegBelowPlane,
                        intersectionPoint.x,
                        intersectionPoint.y,
                        intersectionPoint.z,
                    )
                firstLegTree.traverse(testPointEdgeIterator, firstLegValue)
                if (testPointEdgeIterator.isOnEdge()) {
                    throw IllegalArgumentException(
                        "Intersection point landed on an edge -- illegal path",
                    )
                }
                val intersectionPointInSet =
                    if ((testPointEdgeIterator.getCrossingCount() and 1) == 0) {
                        testPointInSet
                    } else {
                        !testPointInSet
                    }

                val travelEdgeIterator =
                    createLinearCrossingEdgeIterator(
                        intersectionPoint,
                        secondLegPlane,
                        secondLegAbovePlane,
                        secondLegBelowPlane,
                        x,
                        y,
                        z,
                    )
                secondLegTree.traverse(travelEdgeIterator, secondLegValue)
                return travelEdgeIterator.isOnEdge() ||
                    if ((travelEdgeIterator.getCrossingCount() and 1) == 0) {
                        intersectionPointInSet
                    } else {
                        !intersectionPointInSet
                    }
            } catch (_: IllegalArgumentException) {
                val edgeIterator =
                    DualCrossingEdgeIterator(
                        testPoint,
                        firstLegPlane,
                        firstLegAbovePlane,
                        firstLegBelowPlane,
                        secondLegPlane,
                        secondLegAbovePlane,
                        secondLegBelowPlane,
                        x,
                        y,
                        z,
                        intersectionPoint,
                    )
                firstLegTree.traverse(edgeIterator, firstLegValue)
                if (edgeIterator.isOnEdge()) {
                    return true
                }
                secondLegTree.traverse(edgeIterator, secondLegValue)
                return edgeIterator.isOnEdge() ||
                    if ((edgeIterator.getCrossingCount() and 1) == 0) testPointInSet else !testPointInSet
            }
        }

        override fun compareTo(other: TraversalStrategy): Int =
            traversalDistance.compareTo(other.traversalDistance)

        override fun toString(): String =
            "{firstLegValue=$firstLegValue; secondLegValue=$secondLegValue; " +
                "firstLegPlane=$firstLegPlane; secondLegPlane=$secondLegPlane; " +
                "intersectionPoint=$intersectionPoint}"
    }

    private interface EdgeIterator {
        fun matches(edge: Edge): Boolean
    }

    private interface CountingEdgeIterator : EdgeIterator {
        fun getCrossingCount(): Int

        fun isOnEdge(): Boolean
    }

    private class Node(
        val edge: Edge,
        val low: Double,
        val high: Double,
    ) {
        var left: Node? = null
        var right: Node? = null
        var max: Double = high

        fun traverse(edgeIterator: EdgeIterator, minValue: Double, maxValue: Double): Boolean {
            if (minValue <= max) {
                if (minValue <= high && maxValue >= low) {
                    if (!edgeIterator.matches(edge)) {
                        return false
                    }
                }
                val leftChild = left
                if (leftChild != null && !leftChild.traverse(edgeIterator, minValue, maxValue)) {
                    return false
                }
                val rightChild = right
                if (rightChild != null &&
                    maxValue >= low &&
                    !rightChild.traverse(edgeIterator, minValue, maxValue)
                ) {
                    return false
                }
            }
            return true
        }
    }

    private abstract class Tree(allEdges: List<Edge>) {
        private val rootNode: Node?

        init {
            val nodes = Array(allEdges.size) { i ->
                val edge = allEdges[i]
                Node(edge, getMinimum(edge), getMaximum(edge))
            }
            nodes.sortWith { left, right ->
                val ret = left.low.compareTo(right.low)
                if (ret == 0) left.max.compareTo(right.max) else ret
            }
            rootNode = createTree(nodes, 0, nodes.size - 1)
        }

        protected abstract fun getMinimum(edge: Edge): Double

        protected abstract fun getMaximum(edge: Edge): Double

        fun traverse(edgeIterator: EdgeIterator, value: Double): Boolean =
            traverse(edgeIterator, value, value)

        fun traverse(edgeIterator: EdgeIterator, minValue: Double, maxValue: Double): Boolean =
            rootNode?.traverse(edgeIterator, minValue, maxValue) ?: true

        companion object {
            private fun createTree(edges: Array<Node>, low: Int, high: Int): Node? {
                if (low > high) {
                    return null
                }
                val mid = (low + high) ushr 1
                val newNode = edges[mid]
                newNode.left = createTree(edges, low, mid - 1)
                newNode.right = createTree(edges, mid + 1, high)
                newNode.left?.let { newNode.max = max(newNode.max, it.max) }
                newNode.right?.let { newNode.max = max(newNode.max, it.max) }
                return newNode
            }
        }
    }

    private class ZTree(allEdges: List<Edge>) : Tree(allEdges) {
        override fun getMinimum(edge: Edge): Double = edge.planeBounds.getMinimumZ()!!

        override fun getMaximum(edge: Edge): Double = edge.planeBounds.getMaximumZ()!!
    }

    private class YTree(allEdges: List<Edge>) : Tree(allEdges) {
        override fun getMinimum(edge: Edge): Double = edge.planeBounds.getMinimumY()!!

        override fun getMaximum(edge: Edge): Double = edge.planeBounds.getMaximumY()!!
    }

    private class XTree(allEdges: List<Edge>) : Tree(allEdges) {
        override fun getMinimum(edge: Edge): Double = edge.planeBounds.getMinimumX()!!

        override fun getMaximum(edge: Edge): Double = edge.planeBounds.getMaximumX()!!
    }

    private inner class IntersectorEdgeIterator(
        private val plane: Plane,
        private val notablePoints: Array<GeoPoint>,
        private val bounds: Array<out Membership>,
    ) : EdgeIterator {
        override fun matches(edge: Edge): Boolean =
            !plane.intersects(
                planetModel,
                edge.plane,
                notablePoints,
                edge.notablePoints,
                bounds,
                edge.startPlane,
                edge.endPlane,
            )
    }

    private class IntersectorShapeIterator(
        private val shape: GeoShape,
    ) : EdgeIterator {
        override fun matches(edge: Edge): Boolean =
            !shape.intersects(edge.plane, edge.notablePoints, edge.startPlane, edge.endPlane)
    }

    private inner class FullLinearCrossingEdgeIterator(
        testPoint: GeoPoint,
        private val plane: Plane,
        private val abovePlane: Plane,
        private val belowPlane: Plane,
        private val thePointX: Double,
        private val thePointY: Double,
        private val thePointZ: Double,
    ) : CountingEdgeIterator {
        private val bound: Membership
        private var onEdge = false
        private var aboveCrossingCount = 0
        private var belowCrossingCount = 0

        init {
            require(!plane.isNumericallyIdentical(testPoint as Vector)) {
                "Plane vector identical to testpoint vector"
            }
            this.bound = SidedPlane(plane, testPoint)
        }

        override fun getCrossingCount(): Int = min(aboveCrossingCount, belowCrossingCount)

        override fun isOnEdge(): Boolean = onEdge

        override fun matches(edge: Edge): Boolean {
            if (edge.isWithin(thePointX, thePointY, thePointZ)) {
                onEdge = true
                return false
            }

            val planeCrossings =
                plane.findIntersections(planetModel, edge.plane, bound, edge.startPlane, edge.endPlane)
            if (planeCrossings != null && planeCrossings.isEmpty()) {
                if (!plane.evaluateIsZero(edge.startPoint) && !plane.evaluateIsZero(edge.endPoint)) {
                    return true
                }
            }

            aboveCrossingCount += countCrossings(edge, abovePlane, bound)
            belowCrossingCount += countCrossings(edge, belowPlane, bound)
            return true
        }

        private fun countCrossings(
            edge: Edge,
            envelopePlane: Plane,
            envelopeBound: Membership,
        ): Int {
            val intersections =
                edge.plane.findIntersections(planetModel, envelopePlane, envelopeBound) ?: return 0
            var crossings = 0
            for (intersection in intersections) {
                if (edge.startPlane.strictlyWithin(intersection) &&
                    edge.endPlane.strictlyWithin(intersection)
                ) {
                    if (edgeCrossesEnvelope(edge.plane, intersection, envelopePlane)) {
                        crossings++
                    }
                }
            }
            return crossings
        }

        private fun edgeCrossesEnvelope(
            edgePlane: Plane,
            intersectionPoint: GeoPoint,
            envelopePlane: Plane,
        ): Boolean {
            val adjoiningPoints =
                findAdjoiningPoints(edgePlane, intersectionPoint, envelopePlane) ?: return true
            var withinCount = 0
            for (adjoining in adjoiningPoints) {
                if (plane.evaluateIsZero(adjoining) && bound.isWithin(adjoining)) {
                    withinCount++
                }
            }
            return (withinCount and 1) != 0
        }
    }

    private inner class SectorLinearCrossingEdgeIterator(
        testPoint: GeoPoint,
        private val plane: Plane,
        private val abovePlane: Plane,
        private val belowPlane: Plane,
        private val thePointX: Double,
        private val thePointY: Double,
        private val thePointZ: Double,
    ) : CountingEdgeIterator {
        private val bound1: Membership
        private val bound2: Membership
        private var onEdge = false
        private var aboveCrossingCount = 0
        private var belowCrossingCount = 0

        init {
            val bound1Plane = SidedPlane(thePointX, thePointY, thePointZ, plane, testPoint)
            val bound2Plane = SidedPlane(testPoint, plane, thePointX, thePointY, thePointZ)
            require(!bound1Plane.isFunctionallyIdentical(bound2Plane)) {
                "Sector iterator unreliable when bounds planes are functionally identical"
            }
            // Also check numerical identity matching Lucene's SectorLinearCrossingEdgeIterator
            require(!bound1Plane.isNumericallyIdentical(bound2Plane)) {
                "Sector iterator unreliable when bounds planes are numerically identical"
            }
            this.bound1 = bound1Plane
            this.bound2 = bound2Plane
        }

        override fun getCrossingCount(): Int = min(aboveCrossingCount, belowCrossingCount)

        override fun isOnEdge(): Boolean = onEdge

        override fun matches(edge: Edge): Boolean {
            if (edge.isWithin(thePointX, thePointY, thePointZ)) {
                onEdge = true
                return false
            }

            val planeCrossings =
                plane.findIntersections(
                    planetModel,
                    edge.plane,
                    bound1,
                    bound2,
                    edge.startPlane,
                    edge.endPlane,
                )
            if (planeCrossings != null && planeCrossings.isEmpty()) {
                if (!plane.evaluateIsZero(edge.startPoint) && !plane.evaluateIsZero(edge.endPoint)) {
                    return true
                }
            }

            aboveCrossingCount += countCrossings(edge, abovePlane, bound1, bound2)
            belowCrossingCount += countCrossings(edge, belowPlane, bound1, bound2)
            return true
        }

        private fun countCrossings(
            edge: Edge,
            envelopePlane: Plane,
            envelopeBound1: Membership,
            envelopeBound2: Membership,
        ): Int {
            val intersections =
                edge.plane.findIntersections(
                    planetModel,
                    envelopePlane,
                    envelopeBound1,
                    envelopeBound2,
                ) ?: return 0
            var crossings = 0
            for (intersection in intersections) {
                if (edge.startPlane.strictlyWithin(intersection) &&
                    edge.endPlane.strictlyWithin(intersection)
                ) {
                    if (edgeCrossesEnvelope(edge.plane, intersection, envelopePlane)) {
                        crossings++
                    }
                }
            }
            return crossings
        }

        private fun edgeCrossesEnvelope(
            edgePlane: Plane,
            intersectionPoint: GeoPoint,
            envelopePlane: Plane,
        ): Boolean {
            val adjoiningPoints =
                findAdjoiningPoints(edgePlane, intersectionPoint, envelopePlane) ?: return true
            var withinCount = 0
            for (adjoining in adjoiningPoints) {
                if (plane.evaluateIsZero(adjoining) &&
                    bound1.isWithin(adjoining) &&
                    bound2.isWithin(adjoining)
                ) {
                    withinCount++
                }
            }
            return (withinCount and 1) != 0
        }
    }

    private inner class DualCrossingEdgeIterator(
        private val testPoint: GeoPoint,
        private val testPointPlane: Plane,
        private val testPointAbovePlane: Plane,
        private val testPointBelowPlane: Plane,
        private val travelPlane: Plane,
        private val travelAbovePlane: Plane,
        private val travelBelowPlane: Plane,
        private val thePointX: Double,
        private val thePointY: Double,
        private val thePointZ: Double,
        private val intersectionPoint: GeoPoint,
    ) : CountingEdgeIterator {
        private var seenEdges: MutableSet<Edge>? = null

        private val testPointCutoffPlane: SidedPlane
        private val checkPointCutoffPlane: SidedPlane
        private val testPointOtherCutoffPlane: SidedPlane
        private val checkPointOtherCutoffPlane: SidedPlane

        private var computedInsideOutside = false
        private lateinit var testPointInsidePlane: Plane
        private lateinit var testPointOutsidePlane: Plane
        private lateinit var travelInsidePlane: Plane
        private lateinit var travelOutsidePlane: Plane
        private lateinit var insideTestPointCutoffPlane: SidedPlane
        private lateinit var insideTravelCutoffPlane: SidedPlane
        private lateinit var outsideTestPointCutoffPlane: SidedPlane
        private lateinit var outsideTravelCutoffPlane: SidedPlane

        private var onEdge = false
        private var innerCrossingCount = 0
        private var outerCrossingCount = 0

        init {
            val testPointBound1 = SidedPlane(intersectionPoint, testPointPlane, testPoint)
            val testPointBound2 = SidedPlane(testPoint, testPointPlane, intersectionPoint)
            require(!testPointBound1.isFunctionallyIdentical(testPointBound2)) {
                "Dual iterator unreliable when bounds planes are functionally identical"
            }
            this.testPointCutoffPlane = testPointBound1
            this.testPointOtherCutoffPlane = testPointBound2

            val checkPointBound1 =
                SidedPlane(intersectionPoint, travelPlane, thePointX, thePointY, thePointZ)
            val checkPointBound2 =
                SidedPlane(thePointX, thePointY, thePointZ, travelPlane, intersectionPoint)
            require(!checkPointBound1.isFunctionallyIdentical(checkPointBound2)) {
                "Dual iterator unreliable when bounds planes are functionally identical"
            }
            this.checkPointCutoffPlane = checkPointBound1
            this.checkPointOtherCutoffPlane = checkPointBound2
        }

        private fun computeInsideOutside() {
            if (computedInsideOutside) {
                return
            }
            val intersectionBound1 = SidedPlane(testPoint, travelPlane, travelPlane.D)
            val intersectionBound2 =
                SidedPlane(thePointX, thePointY, thePointZ, testPointPlane, testPointPlane.D)

            val aboveAbove =
                travelAbovePlane.findIntersections(
                    planetModel,
                    testPointAbovePlane,
                    intersectionBound1,
                    intersectionBound2,
                )!!
            val aboveBelow =
                travelAbovePlane.findIntersections(
                    planetModel,
                    testPointBelowPlane,
                    intersectionBound1,
                    intersectionBound2,
                )!!
            val belowBelow =
                travelBelowPlane.findIntersections(
                    planetModel,
                    testPointBelowPlane,
                    intersectionBound1,
                    intersectionBound2,
                )!!
            val belowAbove =
                travelBelowPlane.findIntersections(
                    planetModel,
                    testPointAbovePlane,
                    intersectionBound1,
                    intersectionBound2,
                )!!

            val insideInsidePoints: Array<GeoPoint>
            when {
                aboveAbove.isNotEmpty() -> {
                    travelInsidePlane = travelAbovePlane
                    testPointInsidePlane = testPointAbovePlane
                    travelOutsidePlane = travelBelowPlane
                    testPointOutsidePlane = testPointBelowPlane
                    insideInsidePoints = aboveAbove
                }
                aboveBelow.isNotEmpty() -> {
                    travelInsidePlane = travelAbovePlane
                    testPointInsidePlane = testPointBelowPlane
                    travelOutsidePlane = travelBelowPlane
                    testPointOutsidePlane = testPointAbovePlane
                    insideInsidePoints = aboveBelow
                }
                belowBelow.isNotEmpty() -> {
                    travelInsidePlane = travelBelowPlane
                    testPointInsidePlane = testPointBelowPlane
                    travelOutsidePlane = travelAbovePlane
                    testPointOutsidePlane = testPointAbovePlane
                    insideInsidePoints = belowBelow
                }
                belowAbove.isNotEmpty() -> {
                    travelInsidePlane = travelBelowPlane
                    testPointInsidePlane = testPointAbovePlane
                    travelOutsidePlane = travelAbovePlane
                    testPointOutsidePlane = testPointBelowPlane
                    insideInsidePoints = belowAbove
                }
                else -> {
                    error(
                        "Can't find traversal intersection among: $travelAbovePlane, " +
                            "$testPointAbovePlane, $travelBelowPlane, $testPointBelowPlane",
                    )
                }
            }

            val insideInsidePoint = pickProximate(insideInsidePoints)
            val outsideOutsidePoints =
                testPointOutsidePlane.findIntersections(planetModel, travelOutsidePlane)
                    ?: Plane.NO_POINTS
            val outsideOutsidePoint = pickProximate(outsideOutsidePoints)

            insideTravelCutoffPlane =
                SidedPlane(thePointX, thePointY, thePointZ, travelInsidePlane, insideInsidePoint)
            outsideTravelCutoffPlane =
                SidedPlane(thePointX, thePointY, thePointZ, travelInsidePlane, outsideOutsidePoint)
            insideTestPointCutoffPlane =
                SidedPlane(testPoint, testPointInsidePlane, insideInsidePoint)
            outsideTestPointCutoffPlane =
                SidedPlane(testPoint, testPointOutsidePlane, outsideOutsidePoint)

            computedInsideOutside = true
        }

        private fun pickProximate(points: Array<GeoPoint>): GeoPoint {
            if (points.isEmpty()) {
                throw IllegalArgumentException(
                    "No off-plane intersection points were found; can't compute traversal",
                )
            } else if (points.size == 1) {
                return points[0]
            } else {
                val p1dist = computeSquaredDistance(points[0], intersectionPoint)
                val p2dist = computeSquaredDistance(points[1], intersectionPoint)
                return when {
                    p1dist < p2dist -> points[0]
                    p2dist < p1dist -> points[1]
                    else ->
                        throw IllegalArgumentException(
                            "Neither off-plane intersection point matched intersection point; " +
                                "intersection = $intersectionPoint; offplane choice 0: ${points[0]}; " +
                                "offplane choice 1: ${points[1]}",
                        )
                }
            }
        }

        override fun getCrossingCount(): Int = min(innerCrossingCount, outerCrossingCount)

        override fun isOnEdge(): Boolean = onEdge

        override fun matches(edge: Edge): Boolean {
            if (edge.isWithin(thePointX, thePointY, thePointZ)) {
                onEdge = true
                return false
            }

            var seen = seenEdges
            if (seen != null && seen.contains(edge)) {
                return true
            }
            if (seen == null) {
                seen = HashSet()
                seenEdges = seen
            }
            seen.add(edge)

            computeInsideOutside()

            val travelCrossings =
                travelPlane.findIntersections(
                    planetModel,
                    edge.plane,
                    checkPointCutoffPlane,
                    checkPointOtherCutoffPlane,
                    edge.startPlane,
                    edge.endPlane,
                )
            if (travelCrossings != null && travelCrossings.isEmpty()) {
                val testPointCrossings =
                    testPointPlane.findIntersections(
                        planetModel,
                        edge.plane,
                        testPointCutoffPlane,
                        testPointOtherCutoffPlane,
                        edge.startPlane,
                        edge.endPlane,
                    )
                if (testPointCrossings != null && testPointCrossings.isEmpty()) {
                    if (!travelPlane.evaluateIsZero(edge.startPoint) &&
                        !travelPlane.evaluateIsZero(edge.endPoint) &&
                        !testPointPlane.evaluateIsZero(edge.startPoint) &&
                        !testPointPlane.evaluateIsZero(edge.endPoint)
                    ) {
                        return true
                    }
                }
            }

            innerCrossingCount +=
                countCrossings(
                    edge,
                    travelInsidePlane,
                    checkPointCutoffPlane,
                    insideTravelCutoffPlane,
                    testPointInsidePlane,
                    testPointCutoffPlane,
                    insideTestPointCutoffPlane,
                )
            outerCrossingCount +=
                countCrossings(
                    edge,
                    travelOutsidePlane,
                    checkPointCutoffPlane,
                    outsideTravelCutoffPlane,
                    testPointOutsidePlane,
                    testPointCutoffPlane,
                    outsideTestPointCutoffPlane,
                )

            return true
        }

        private fun countCrossings(
            edge: Edge,
            travelEnvelopePlane: Plane,
            travelEnvelopeBound1: Membership,
            travelEnvelopeBound2: Membership,
            testPointEnvelopePlane: Plane,
            testPointEnvelopeBound1: Membership,
            testPointEnvelopeBound2: Membership,
        ): Int {
            val travelIntersections =
                edge.plane.findIntersections(
                    planetModel,
                    travelEnvelopePlane,
                    travelEnvelopeBound1,
                    travelEnvelopeBound2,
                )
            val testPointIntersections =
                edge.plane.findIntersections(
                    planetModel,
                    testPointEnvelopePlane,
                    testPointEnvelopeBound1,
                    testPointEnvelopeBound2,
                )
            var crossings = 0
            if (travelIntersections != null) {
                for (intersection in travelIntersections) {
                    if (edge.startPlane.strictlyWithin(intersection) &&
                        edge.endPlane.strictlyWithin(intersection)
                    ) {
                        var notDup = true
                        if (testPointIntersections != null) {
                            for (otherIntersection in testPointIntersections) {
                                if (edge.startPlane.strictlyWithin(otherIntersection) &&
                                    edge.endPlane.strictlyWithin(otherIntersection) &&
                                    intersection.isNumericallyIdentical(otherIntersection)
                                ) {
                                    notDup = false
                                    break
                                }
                            }
                        }
                        if (!notDup) {
                            continue
                        }
                        if (edgeCrossesEnvelope(edge.plane, intersection, travelEnvelopePlane)) {
                            crossings++
                        }
                    }
                }
            }
            if (testPointIntersections != null) {
                for (intersection in testPointIntersections) {
                    if (edge.startPlane.strictlyWithin(intersection) &&
                        edge.endPlane.strictlyWithin(intersection)
                    ) {
                        if (edgeCrossesEnvelope(edge.plane, intersection, testPointEnvelopePlane)) {
                            crossings++
                        }
                    }
                }
            }
            return crossings
        }

        private fun edgeCrossesEnvelope(
            edgePlane: Plane,
            intersectionPoint: GeoPoint,
            envelopePlane: Plane,
        ): Boolean {
            val adjoiningPoints =
                findAdjoiningPoints(edgePlane, intersectionPoint, envelopePlane) ?: return true
            var withinCount = 0
            for (adjoining in adjoiningPoints) {
                if ((travelPlane.evaluateIsZero(adjoining) &&
                        checkPointCutoffPlane.isWithin(adjoining) &&
                        checkPointOtherCutoffPlane.isWithin(adjoining)) ||
                    (testPointPlane.evaluateIsZero(adjoining) &&
                        testPointCutoffPlane.isWithin(adjoining) &&
                        testPointOtherCutoffPlane.isWithin(adjoining))
                ) {
                    withinCount++
                }
            }
            return (withinCount and 1) != 0
        }
    }

    private fun findAdjoiningPoints(
        plane: Plane,
        pointOnPlane: GeoPoint,
        envelopePlane: Plane,
    ): Array<GeoPoint>? {
        val perpendicular = Vector(plane, pointOnPlane)
        var distanceFactor = 0.0
        for (i in 0 until MAX_ITERATIONS) {
            distanceFactor += DELTA_DISTANCE
            val pointA =
                planetModel.createSurfacePoint(
                    pointOnPlane.x + perpendicular.x * distanceFactor,
                    pointOnPlane.y + perpendicular.y * distanceFactor,
                    pointOnPlane.z + perpendicular.z * distanceFactor,
                )
            val pointB =
                planetModel.createSurfacePoint(
                    pointOnPlane.x - perpendicular.x * distanceFactor,
                    pointOnPlane.y - perpendicular.y * distanceFactor,
                    pointOnPlane.z - perpendicular.z * distanceFactor,
                )
            if (abs(envelopePlane.evaluate(pointA)) > OFF_PLANE_AMOUNT &&
                abs(envelopePlane.evaluate(pointB)) > OFF_PLANE_AMOUNT
            ) {
                return arrayOf(pointA, pointB)
            }
        }
        return null
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GeoComplexPolygon) return false
        return super.equals(other) &&
            testPoint1InSet == other.testPoint1InSet &&
            testPoint1 == other.testPoint1 &&
            pointsList == other.pointsList
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + testPoint1InSet.hashCode()
        result = 31 * result + testPoint1.hashCode()
        result = 31 * result + pointsList.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeInt(output, pointsList.size)
        for (points in pointsList) {
            SerializableObject.writePointArray(output, points)
        }
        testPoint1.write(output)
        SerializableObject.writeBoolean(output, testPoint1InSet)
    }

    override fun toString(): String {
        val edgeDescription = StringBuilder()
        for (shapeStartEdge in shapeStartEdges) {
            fillInEdgeDescription(edgeDescription, shapeStartEdge)
        }
        return "GeoComplexPolygon: {planetmodel=$planetModel, number of shapes=${shapeStartEdges.size}, " +
            "address=${hashCode().toUInt().toString(16)}, testPoint=$testPoint1, " +
            "testPointInSet=$testPoint1InSet, shapes={$edgeDescription}}"
    }

    companion object {
        private const val NEAR_EDGE_CUTOFF: Double = -Vector.MINIMUM_RESOLUTION * 10000.0
        private val halfProportions: DoubleArray = doubleArrayOf(0.5)
        private const val DELTA_DISTANCE: Double = Vector.MINIMUM_RESOLUTION
        private const val MAX_ITERATIONS: Int = 100
        private const val OFF_PLANE_AMOUNT: Double = Vector.MINIMUM_RESOLUTION * 0.1

        private fun computeSquaredDistance(
            checkPoint: GeoPoint,
            intersectionPoint: GeoPoint,
        ): Double {
            val dx = checkPoint.x - intersectionPoint.x
            val dy = checkPoint.y - intersectionPoint.y
            val dz = checkPoint.z - intersectionPoint.z
            return dx * dx + dy * dy + dz * dz
        }

        private fun fillInEdgeDescription(description: StringBuilder, startEdge: Edge) {
            description.append(" {")
            var currentEdge = startEdge
            var edgeCounter = 0
            while (true) {
                if (edgeCounter > 0) {
                    description.append(", ")
                }
                if (edgeCounter >= 20) {
                    description.append("...")
                    break
                }
                description.append(currentEdge.startPoint)
                currentEdge = currentEdge.next!!
                if (currentEdge === startEdge) {
                    break
                }
                edgeCounter++
            }
        }
    }
}
