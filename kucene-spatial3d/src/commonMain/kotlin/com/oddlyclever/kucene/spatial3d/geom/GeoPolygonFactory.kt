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
import kotlin.jvm.JvmOverloads
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Factory for constructing [GeoPolygon] instances (convex, concave, tiled composite polygons with
 * holes, and tree-backed complex polygons) from surface point rings.
 */
public object GeoPolygonFactory {
    private const val SMALL_POLYGON_CUTOFF_EDGES: Int = 100

    /**
     * Create a concave [GeoPolygon] directly from [pointList] on [planetModel] (maximum extent
     * larger than `PI`).
     */
    public fun makeGeoConcavePolygon(
        planetModel: PlanetModel,
        pointList: List<GeoPoint>,
    ): GeoPolygon = GeoConcavePolygon(planetModel, pointList)

    /**
     * Create a convex [GeoPolygon] directly from [pointList] on [planetModel] (maximum extent at
     * most `PI`).
     */
    public fun makeGeoConvexPolygon(
        planetModel: PlanetModel,
        pointList: List<GeoPoint>,
    ): GeoPolygon = GeoConvexPolygon(planetModel, pointList)

    /**
     * Create a concave [GeoPolygon] from [pointList] and optional [holes] on [planetModel].
     */
    public fun makeGeoConcavePolygon(
        planetModel: PlanetModel,
        pointList: List<GeoPoint>,
        holes: List<GeoPolygon>?,
    ): GeoPolygon = GeoConcavePolygon(planetModel, pointList, holes)

    /**
     * Create a convex [GeoPolygon] from [pointList] and optional [holes] on [planetModel].
     */
    public fun makeGeoConvexPolygon(
        planetModel: PlanetModel,
        pointList: List<GeoPoint>,
        holes: List<GeoPolygon>?,
    ): GeoPolygon = GeoConvexPolygon(planetModel, pointList, holes)

    /**
     * Hierarchical description of a polygon ring ([points]) and optional nested [holes].
     */
    public class PolygonDescription @JvmOverloads public constructor(
        /** Exterior boundary vertices for this ring. */
        @JvmField public val points: List<GeoPoint>,
        /** Child hole rings nested inside this polygon. */
        @JvmField public val holes: List<PolygonDescription> = emptyList(),
    )

    /**
     * Build a [GeoPolygon] from [description] on [planetModel] with zero coplanarity leniency,
     * returning `null` if the input ring is degenerate.
     */
    public fun makeGeoPolygon(
        planetModel: PlanetModel,
        description: PolygonDescription,
    ): GeoPolygon? = makeGeoPolygon(planetModel, description, 0.0)

    /**
     * Build a [GeoPolygon] from [description] on [planetModel] with optional edge coplanarity
     * [leniencyValue], returning `null` if the ring or any hole is degenerate.
     */
    public fun makeGeoPolygon(
        planetModel: PlanetModel,
        description: PolygonDescription,
        leniencyValue: Double,
    ): GeoPolygon? {
        val holes: List<GeoPolygon>? =
            if (description.holes.isNotEmpty()) {
                ArrayList<GeoPolygon>(description.holes.size).apply {
                    for (holeDescription in description.holes) {
                        val gp = makeGeoPolygon(planetModel, holeDescription, leniencyValue)
                            ?: return null
                        add(gp)
                    }
                }
            } else {
                null
            }

        if (description.points.size <= SMALL_POLYGON_CUTOFF_EDGES) {
            val firstFiltered = filterPoints(description.points) ?: return null
            val filtered = filterEdges(firstFiltered, leniencyValue) ?: return null
            try {
                return tileFilteredPolygon(planetModel, filtered, holes)
            } catch (_: TileException) {
                // Fall back to GeoComplexPolygon below.
            }
        }
        return makeLargeGeoPolygon(planetModel, listOf(description))
    }

    /**
     * Build a [GeoPolygon] from ordered [pointList] on [planetModel], or `null` if degenerate.
     */
    public fun makeGeoPolygon(
        planetModel: PlanetModel,
        pointList: List<GeoPoint>,
    ): GeoPolygon? = makeGeoPolygon(planetModel, pointList, null)

    /**
     * Build a [GeoPolygon] from [pointList] and optional [holes] on [planetModel], or `null` if
     * degenerate.
     */
    public fun makeGeoPolygon(
        planetModel: PlanetModel,
        pointList: List<GeoPoint>,
        holes: List<GeoPolygon>?,
    ): GeoPolygon? = makeGeoPolygon(planetModel, pointList, holes, 0.0)

    /**
     * Build a [GeoPolygon] from [pointList], optional [holes], and [leniencyValue] on [planetModel],
     * returning `null` if degenerate.
     */
    public fun makeGeoPolygon(
        planetModel: PlanetModel,
        pointList: List<GeoPoint>,
        holes: List<GeoPolygon>?,
        leniencyValue: Double,
    ): GeoPolygon? {
        val firstFiltered = filterPoints(pointList) ?: return null
        val filtered = filterEdges(firstFiltered, leniencyValue) ?: return null

        try {
            return tileFilteredPolygon(planetModel, filtered, holes)
        } catch (e: TileException) {
            if (holes != null && holes.isNotEmpty()) {
                throw IllegalArgumentException(e.message)
            }
            return makeLargeGeoPolygon(planetModel, listOf(PolygonDescription(pointList)))
        }
    }

    private fun tileFilteredPolygon(
        planetModel: PlanetModel,
        filteredPointList: List<GeoPoint>,
        holes: List<GeoPolygon>?,
    ): GeoPolygon {
        val centerOfMass = getCenterOfMass(planetModel, filteredPointList)
        val isCenterOfMassInside = isInsidePolygon(centerOfMass, filteredPointList)
        if (isCenterOfMassInside != null) {
            return generateGeoPolygon(
                planetModel,
                filteredPointList,
                holes,
                centerOfMass,
                isCenterOfMassInside,
            )
        }

        val generator = Random(1234)
        for (counter in 0 until 1_000_000) {
            val pole = pickPole(generator, planetModel, filteredPointList)
            val isPoleInside = isInsidePolygon(pole, filteredPointList)
            if (isPoleInside != null) {
                return generateGeoPolygon(
                    planetModel,
                    filteredPointList,
                    holes,
                    pole,
                    isPoleInside,
                )
            }
        }
        throw IllegalArgumentException(
            "cannot find a point that is inside the polygon $filteredPointList",
        )
    }

    private fun getCenterOfMass(planetModel: PlanetModel, points: List<GeoPoint>): GeoPoint {
        var x = 0.0
        var y = 0.0
        var z = 0.0
        for (point in points) {
            x += point.x
            y += point.y
            z += point.z
        }
        return planetModel.createSurfacePoint(x, y, z)
    }

    /**
     * Build a tree-backed complex [GeoPolygon] from [shapesList] on [planetModel] without convex
     * tiling, optimized for large polygons and arbitrarily nested holes.
     */
    public fun makeLargeGeoPolygon(
        planetModel: PlanetModel,
        shapesList: List<PolygonDescription>,
    ): GeoPolygon {
        val pointsList = ArrayList<List<GeoPoint>>()
        var testPointShape: BestShape? = null
        for (shape in shapesList) {
            testPointShape = convertPolygon(pointsList, shape, testPointShape, true)
        }

        val bestShape =
            testPointShape
                ?: throw IllegalArgumentException(
                    "couldn't find a non-degenerate polygon for in-set determination",
                )

        val centerOfMass = getCenterOfMass(planetModel, bestShape.points)
        bestShape.createGeoComplexPolygon(planetModel, pointsList, centerOfMass)?.let { return it }

        val generator = Random(1234)
        for (counter in 0 until 1_000_000) {
            val pole = pickPole(generator, planetModel, bestShape.points)
            bestShape.createGeoComplexPolygon(planetModel, pointsList, pole)?.let { return it }
        }
        throw IllegalArgumentException("cannot find a point that is inside the polygon $bestShape")
    }

    private fun convertPolygon(
        pointsList: MutableList<List<GeoPoint>>,
        shape: PolygonDescription,
        currentBest: BestShape?,
        mustBeInside: Boolean,
    ): BestShape? {
        var testPointShape = currentBest
        val filteredPoints = filterPoints(shape.points) ?: return testPointShape

        if (shape.holes.isEmpty()) {
            if (testPointShape == null || testPointShape.points.size > filteredPoints.size) {
                testPointShape = BestShape(filteredPoints, mustBeInside)
            }
        }

        pointsList.add(filteredPoints)

        for (hole in shape.holes) {
            testPointShape = convertPolygon(pointsList, hole, testPointShape, !mustBeInside)
        }
        return testPointShape
    }

    private class BestShape(
        val points: List<GeoPoint>,
        val poleMustBeInside: Boolean,
    ) {
        fun createGeoComplexPolygon(
            planetModel: PlanetModel,
            pointsList: List<List<GeoPoint>>,
            testPoint: GeoPoint,
        ): GeoComplexPolygon? {
            val isTestPointInside = isInsidePolygon(testPoint, points) ?: return null
            return try {
                if (isTestPointInside == poleMustBeInside) {
                    GeoComplexPolygon(planetModel, pointsList, testPoint, isTestPointInside)
                } else {
                    GeoComplexPolygon(
                        planetModel,
                        pointsList,
                        GeoPoint(-testPoint.x, -testPoint.y, -testPoint.z),
                        !isTestPointInside,
                    )
                }
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    internal fun generateGeoPolygon(
        planetModel: PlanetModel,
        filteredPointList: List<GeoPoint>,
        holes: List<GeoPolygon>?,
        testPoint: GeoPoint,
        testPointInside: Boolean,
    ): GeoPolygon {
        val initialPlane = SidedPlane(testPoint, filteredPointList[0], filteredPointList[1])
        var rval = GeoCompositePolygon(planetModel)
        var seenConcave = MutableBoolean()
        val testPointExcluded =
            buildPolygonShape(
                rval,
                seenConcave,
                planetModel,
                filteredPointList,
                InternalEdgeSet(),
                0,
                1,
                initialPlane,
                holes,
                testPoint,
            )
        if (!testPointExcluded) {
            if (testPointInside) {
                rval = GeoCompositePolygon(planetModel)
                seenConcave = MutableBoolean()
                buildPolygonShape(
                    rval,
                    seenConcave,
                    planetModel,
                    filteredPointList,
                    InternalEdgeSet(),
                    0,
                    1,
                    initialPlane,
                    holes,
                    null,
                )
                return rval
            }
            rval = GeoCompositePolygon(planetModel)
            seenConcave = MutableBoolean()
            buildPolygonShape(
                rval,
                seenConcave,
                planetModel,
                filteredPointList,
                InternalEdgeSet(),
                0,
                1,
                SidedPlane(initialPlane),
                holes,
                null,
            )
            return rval
        } else {
            if (!testPointInside) {
                return rval
            }
            rval = GeoCompositePolygon(planetModel)
            seenConcave = MutableBoolean()
            buildPolygonShape(
                rval,
                seenConcave,
                planetModel,
                filteredPointList,
                InternalEdgeSet(),
                0,
                1,
                SidedPlane(initialPlane),
                holes,
                null,
            )
            return rval
        }
    }

    internal fun filterPoints(input: List<GeoPoint>): List<GeoPoint>? {
        if (input.size < 3) {
            return null
        }
        val noIdenticalPoints = ArrayList<GeoPoint>(input.size)
        var startIndex = -1
        val comparePoint = input[0]
        for (i in 0 until input.size - 1) {
            val thePoint = input[getLegalIndex(-i - 1, input.size)]
            if (!thePoint.isNumericallyIdentical(comparePoint)) {
                startIndex = getLegalIndex(-i, input.size)
                break
            }
        }
        if (startIndex == -1) {
            return null
        }

        var currentIndex = startIndex
        while (true) {
            val currentPoint = input[currentIndex]
            noIdenticalPoints.add(currentPoint)
            while (true) {
                currentIndex = getLegalIndex(currentIndex + 1, input.size)
                if (currentIndex == startIndex) {
                    break
                }
                val nextNonIdenticalPoint = input[currentIndex]
                if (!nextNonIdenticalPoint.isNumericallyIdentical(currentPoint)) {
                    break
                }
            }
            if (currentIndex == startIndex) {
                break
            }
        }

        if (noIdenticalPoints.size < 3) {
            return null
        }
        return noIdenticalPoints
    }

    internal fun filterEdges(
        noIdenticalPoints: List<GeoPoint>,
        leniencyValue: Double,
    ): List<GeoPoint>? {
        for (i in noIdenticalPoints.indices) {
            val resultPath = findSafePath(noIdenticalPoints, i, leniencyValue)
            if (resultPath?.previous != null) {
                val rval = ArrayList<GeoPoint>(noIdenticalPoints.size)
                resultPath.fillInList(rval)
                return rval
            }
        }
        return null
    }

    private fun findSafePath(
        points: List<GeoPoint>,
        startIndex: Int,
        leniencyValue: Double,
    ): SafePath? {
        var safePath: SafePath? = null
        var i = startIndex
        while (i < startIndex + points.size) {
            val startPointIndex = getLegalIndex(i - 1, points.size)
            val startPoint = points[startPointIndex]
            var endPointIndex = getLegalIndex(i, points.size)
            var endPoint = points[endPointIndex]

            if (startPoint.isNumericallyIdentical(endPoint)) {
                i++
                continue
            }
            while (true) {
                val nextPointIndex = getLegalIndex(endPointIndex + 1, points.size)
                val nextPoint = points[nextPointIndex]
                if (startPoint.isNumericallyIdentical(nextPoint)) {
                    return null
                }
                if (!Plane.arePointsCoplanar(startPoint, endPoint, nextPoint)) {
                    break
                }
                if (endPointIndex == startIndex) {
                    return null
                }
                endPointIndex = nextPointIndex
                endPoint = nextPoint
                i++
            }

            if (safePath != null && endPointIndex == startIndex) {
                break
            }
            val currentPlane = Plane(startPoint, endPoint)
            safePath = SafePath(safePath, endPoint, endPointIndex, currentPlane)
            i++
        }
        return safePath
    }

    private fun pickPole(
        generator: Random,
        planetModel: PlanetModel,
        points: List<GeoPoint>,
    ): GeoPoint {
        val pointIndex = generator.nextInt(points.size)
        val closePoint = points[pointIndex]
        val angle = generator.nextDouble() * PI * 2.0 - PI
        var maxArcDistance = points[0].arcDistance(points[1])
        val trialArcDistance = points[0].arcDistance(points[2])
        if (trialArcDistance > maxArcDistance) {
            maxArcDistance = trialArcDistance
        }
        val arcDistance = maxArcDistance - generator.nextDouble() * maxArcDistance
        val x = cos(arcDistance)
        val sinArcDistance = sin(arcDistance)
        val y = cos(angle) * sinArcDistance
        val z = sin(angle) * sinArcDistance

        val sinLatitude = sin(closePoint.getLatitude())
        val cosLatitude = cos(closePoint.getLatitude())
        val sinLongitude = sin(closePoint.getLongitude())
        val cosLongitude = cos(closePoint.getLongitude())

        val x1 = x * cosLatitude - z * sinLatitude
        val y1 = y
        val z1 = x * sinLatitude + z * cosLatitude
        val x2 = x1 * cosLongitude - y1 * sinLongitude
        val y2 = x1 * sinLongitude + y1 * cosLongitude
        val z2 = z1
        return planetModel.createSurfacePoint(x2, y2, z2)
    }

    private fun isInsidePolygon(point: GeoPoint, polyPoints: List<GeoPoint>): Boolean? {
        val latitude = point.getLatitude()
        val longitude = point.getLongitude()
        val sinLatitude = sin(latitude)
        val cosLatitude = cos(latitude)
        val sinLongitude = sin(longitude)
        val cosLongitude = cos(longitude)

        var arcDistance = 0.0
        var prevAngle: Double? = null
        for (polyPoint in polyPoints) {
            val angle =
                computeAngle(polyPoint, sinLatitude, cosLatitude, sinLongitude, cosLongitude)
                    ?: return null
            if (prevAngle != null) {
                var angleDelta = angle - prevAngle
                if (angleDelta < -PI) {
                    angleDelta += PI * 2.0
                }
                if (angleDelta > PI) {
                    angleDelta -= PI * 2.0
                }
                if (abs(angleDelta - PI) < Vector.MINIMUM_ANGULAR_RESOLUTION) {
                    return null
                }
                arcDistance += angleDelta
            }
            prevAngle = angle
        }
        if (prevAngle != null) {
            val lastAngle =
                computeAngle(polyPoints[0], sinLatitude, cosLatitude, sinLongitude, cosLongitude)
                    ?: return null
            var angleDelta = lastAngle - prevAngle
            if (angleDelta < -PI) {
                angleDelta += PI * 2.0
            }
            if (angleDelta > PI) {
                angleDelta -= PI * 2.0
            }
            if (abs(angleDelta - PI) < Vector.MINIMUM_ANGULAR_RESOLUTION) {
                return null
            }
            arcDistance += angleDelta
        }

        if (abs(arcDistance) < Vector.MINIMUM_ANGULAR_RESOLUTION) {
            return null
        }
        return arcDistance > 0.0
    }

    private fun computeAngle(
        point: GeoPoint,
        sinLatitude: Double,
        cosLatitude: Double,
        sinLongitude: Double,
        cosLongitude: Double,
    ): Double? {
        val x1 = point.x * cosLongitude + point.y * sinLongitude
        val y1 = -point.x * sinLongitude + point.y * cosLongitude
        val z1 = point.z

        val y2 = y1
        val z2 = -x1 * sinLatitude + z1 * cosLatitude
        if (sqrt(y2 * y2 + z2 * z2) < Vector.MINIMUM_RESOLUTION) {
            return null
        }
        return atan2(z2, y2)
    }

    internal fun buildPolygonShape(
        rval: GeoCompositePolygon,
        seenConcave: MutableBoolean,
        planetModel: PlanetModel,
        pointsList: List<GeoPoint>,
        internalEdges: InternalEdgeSet,
        startPointIndex: Int,
        endPointIndex: Int,
        startingEdge: SidedPlane,
        holes: List<GeoPolygon>?,
        testPoint: GeoPoint?,
    ): Boolean {
        val edgeBuffer =
            EdgeBuffer(pointsList, internalEdges, startPointIndex, endPointIndex, startingEdge)

        var stoppingPoint = edgeBuffer.pickOne()
        var currentEdge = stoppingPoint

        while (true) {
            if (currentEdge == null) {
                break
            }

            val foundIt =
                findConvexPolygon(planetModel, currentEdge, rval, edgeBuffer, holes, testPoint)
                    ?: return false

            if (foundIt) {
                stoppingPoint = edgeBuffer.pickOne()
                currentEdge = stoppingPoint
                continue
            }

            currentEdge = edgeBuffer.getNext(currentEdge)
            if (currentEdge === stoppingPoint) {
                break
            }
        }

        var foundBadEdge = false
        for (checkEdge in edgeBuffer) {
            val flippedPlane = SidedPlane(checkEdge.plane)
            for (confirmEdge in edgeBuffer) {
                if (confirmEdge === checkEdge) {
                    continue
                }
                val thePoint: GeoPoint? =
                    when {
                        checkEdge.startPoint !== confirmEdge.startPoint &&
                            checkEdge.endPoint !== confirmEdge.startPoint &&
                            !flippedPlane.isWithin(confirmEdge.startPoint) -> confirmEdge.startPoint
                        checkEdge.startPoint !== confirmEdge.endPoint &&
                            checkEdge.endPoint !== confirmEdge.endPoint &&
                            !flippedPlane.isWithin(confirmEdge.endPoint) -> confirmEdge.endPoint
                        else -> null
                    }
                if (thePoint != null) {
                    foundBadEdge = true
                    if (Plane.arePointsCoplanar(checkEdge.startPoint, checkEdge.endPoint, thePoint)) {
                        continue
                    }
                    val thirdPartPoints = listOf(checkEdge.startPoint, checkEdge.endPoint, thePoint)
                    val thirdPartInternal = InternalEdgeSet(2)
                    thirdPartInternal.set(0, checkEdge.isInternal)
                    thirdPartInternal.set(1, true)
                    val convexPart =
                        GeoConvexPolygon(
                            planetModel,
                            thirdPartPoints,
                            holes,
                            thirdPartInternal,
                            true,
                        )
                    rval.addShape(convexPart)

                    var loopEdge = edgeBuffer.getPrevious(checkEdge)!!
                    val firstPartPoints = ArrayList<GeoPoint>()
                    val firstPartInternal = InternalEdgeSet()
                    var i = 0
                    while (true) {
                        firstPartPoints.add(loopEdge.endPoint)
                        if (loopEdge.endPoint === thePoint) {
                            break
                        }
                        firstPartInternal.set(i++, loopEdge.isInternal)
                        loopEdge = edgeBuffer.getPrevious(loopEdge)!!
                    }
                    firstPartInternal.set(i, true)
                    if (!buildPolygonShape(
                            rval,
                            seenConcave,
                            planetModel,
                            firstPartPoints,
                            firstPartInternal,
                            firstPartPoints.size - 1,
                            0,
                            SidedPlane(checkEdge.endPoint, false, checkEdge.startPoint, thePoint),
                            holes,
                            testPoint,
                        )
                    ) {
                        return false
                    }

                    val secondPartPoints = ArrayList<GeoPoint>()
                    val secondPartInternal = InternalEdgeSet()
                    loopEdge = edgeBuffer.getNext(checkEdge)!!
                    i = 0
                    while (true) {
                        secondPartPoints.add(loopEdge.startPoint)
                        if (loopEdge.startPoint === thePoint) {
                            break
                        }
                        secondPartInternal.set(i++, loopEdge.isInternal)
                        loopEdge = edgeBuffer.getNext(loopEdge)!!
                    }
                    secondPartInternal.set(i, true)
                    if (!buildPolygonShape(
                            rval,
                            seenConcave,
                            planetModel,
                            secondPartPoints,
                            secondPartInternal,
                            secondPartPoints.size - 1,
                            0,
                            SidedPlane(checkEdge.startPoint, false, checkEdge.endPoint, thePoint),
                            holes,
                            testPoint,
                        )
                    ) {
                        return false
                    }

                    return true
                }
            }
        }

        if (foundBadEdge) {
            throw TileException(
                "Could not tile polygon; found a pathological coplanarity that couldn't be addressed",
            )
        }

        return makeConcavePolygon(planetModel, rval, seenConcave, edgeBuffer, holes, testPoint)
    }

    private fun makeConcavePolygon(
        planetModel: PlanetModel,
        rval: GeoCompositePolygon,
        seenConcave: MutableBoolean,
        edgeBuffer: EdgeBuffer,
        holes: List<GeoPolygon>?,
        testPoint: GeoPoint?,
    ): Boolean {
        if (edgeBuffer.size() == 0) {
            return true
        }
        require(!seenConcave.value) { "Illegal polygon; polygon edges intersect each other" }
        seenConcave.value = true
        require(edgeBuffer.size() >= 3) { "Illegal polygon; polygon edges intersect each other" }

        val points = ArrayList<GeoPoint>(edgeBuffer.size())
        val internalEdges = InternalEdgeSet(edgeBuffer.size() - 1)

        var edge = edgeBuffer.pickOne()!!
        var isInternal = false
        for (i in 0 until edgeBuffer.size()) {
            points.add(edge.startPoint)
            if (i < edgeBuffer.size() - 1) {
                internalEdges.set(i, edge.isInternal)
            } else {
                isInternal = edge.isInternal
            }
            edge = edgeBuffer.getNext(edge)!!
        }

        try {
            if (testPoint != null && holes != null && holes.isNotEmpty()) {
                val testPolygon =
                    GeoConcavePolygon(planetModel, points, null, internalEdges, isInternal)
                if (testPolygon.isWithin(testPoint)) {
                    return false
                }
            }

            val realPolygon =
                GeoConcavePolygon(planetModel, points, holes, internalEdges, isInternal)
            if (testPoint != null && (holes == null || holes.isEmpty())) {
                if (realPolygon.isWithin(testPoint)) {
                    return false
                }
            }

            rval.addShape(realPolygon)
            return true
        } catch (e: IllegalArgumentException) {
            throw TileException(e.message ?: "Failed to build concave polygon")
        }
    }

    private fun hasPointInsideTentativePolygon(
        edgeBuffer: EdgeBuffer,
        includedEdges: Set<Edge>,
        extension: Edge,
        returnBoundary: SidedPlane?,
        excludedStartPoint: GeoPoint,
        excludedEndPoint: GeoPoint,
    ): Boolean {
        for (edge in edgeBuffer) {
            if (!includedEdges.contains(edge) && edge !== extension) {
                if (edge.startPoint !== excludedStartPoint &&
                    isWithin(edge.startPoint, includedEdges, extension, returnBoundary)
                ) {
                    return true
                }
                if (edge.endPoint !== excludedEndPoint &&
                    isWithin(edge.endPoint, includedEdges, extension, returnBoundary)
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun findConvexPolygon(
        planetModel: PlanetModel,
        currentEdge: Edge,
        rval: GeoCompositePolygon,
        edgeBuffer: EdgeBuffer,
        holes: List<GeoPolygon>?,
        testPoint: GeoPoint?,
    ): Boolean? {
        val includedEdges = HashSet<Edge>()
        includedEdges.add(currentEdge)
        var firstEdge = currentEdge
        var lastEdge = currentEdge

        while (true) {
            if (firstEdge.startPoint === lastEdge.endPoint) {
                break
            }
            val newLastEdge = edgeBuffer.getNext(lastEdge)!!
            if (Plane.arePointsCoplanar(lastEdge.startPoint, lastEdge.endPoint, newLastEdge.endPoint)) {
                break
            }
            if (lastEdge.plane.isFunctionallyIdentical(newLastEdge.plane)) {
                throw TileException(
                    "Two adjacent edge planes are effectively parallel despite filtering; give up on tiling",
                )
            }
            if (isWithin(newLastEdge.endPoint, includedEdges)) {
                val returnBoundary: SidedPlane?
                if (firstEdge.startPoint !== newLastEdge.endPoint) {
                    if (Plane.arePointsCoplanar(
                            firstEdge.endPoint,
                            firstEdge.startPoint,
                            newLastEdge.endPoint,
                        ) || Plane.arePointsCoplanar(
                            firstEdge.startPoint,
                            newLastEdge.endPoint,
                            newLastEdge.startPoint,
                        )
                    ) {
                        break
                    }
                    returnBoundary =
                        SidedPlane(firstEdge.endPoint, firstEdge.startPoint, newLastEdge.endPoint)
                } else {
                    returnBoundary = null
                }

                if (!hasPointInsideTentativePolygon(
                        edgeBuffer,
                        includedEdges,
                        newLastEdge,
                        returnBoundary,
                        newLastEdge.endPoint,
                        firstEdge.startPoint,
                    )
                ) {
                    includedEdges.add(newLastEdge)
                    lastEdge = newLastEdge
                    continue
                }
            }
            break
        }

        while (true) {
            if (firstEdge.startPoint === lastEdge.endPoint) {
                break
            }
            val newFirstEdge = edgeBuffer.getPrevious(firstEdge)!!
            if (Plane.arePointsCoplanar(
                    newFirstEdge.startPoint,
                    newFirstEdge.endPoint,
                    firstEdge.endPoint,
                )
            ) {
                break
            }
            if (firstEdge.plane.isFunctionallyIdentical(newFirstEdge.plane)) {
                throw TileException(
                    "Two adjacent edge planes are effectively parallel despite filtering; give up on tiling",
                )
            }
            if (isWithin(newFirstEdge.startPoint, includedEdges)) {
                val returnBoundary: SidedPlane?
                if (newFirstEdge.startPoint !== lastEdge.endPoint) {
                    if (Plane.arePointsCoplanar(
                            lastEdge.startPoint,
                            lastEdge.endPoint,
                            newFirstEdge.startPoint,
                        ) || Plane.arePointsCoplanar(
                            lastEdge.endPoint,
                            newFirstEdge.startPoint,
                            newFirstEdge.endPoint,
                        )
                    ) {
                        break
                    }
                    returnBoundary =
                        SidedPlane(lastEdge.startPoint, lastEdge.endPoint, newFirstEdge.startPoint)
                } else {
                    returnBoundary = null
                }

                if (!hasPointInsideTentativePolygon(
                        edgeBuffer,
                        includedEdges,
                        newFirstEdge,
                        returnBoundary,
                        lastEdge.endPoint,
                        newFirstEdge.startPoint,
                    )
                ) {
                    includedEdges.add(newFirstEdge)
                    firstEdge = newFirstEdge
                    continue
                }
            }
            break
        }

        if (includedEdges.size < 2) {
            return false
        }

        val points = ArrayList<GeoPoint>(includedEdges.size + 1)
        val internalEdges = InternalEdgeSet(includedEdges.size)
        val returnIsInternal: Boolean

        if (firstEdge.startPoint === lastEdge.endPoint) {
            if (includedEdges.size < 3) {
                return false
            }
            if (firstEdge.plane.isFunctionallyIdentical(lastEdge.plane)) {
                throw TileException(
                    "Two adjacent edge planes are effectively parallel despite filtering; give up on tiling",
                )
            }

            var edge = firstEdge
            points.add(edge.startPoint)
            var k = 0
            while (true) {
                if (edge === lastEdge) {
                    break
                }
                points.add(edge.endPoint)
                internalEdges.set(k++, edge.isInternal)
                edge = edgeBuffer.getNext(edge)!!
            }
            returnIsInternal = lastEdge.isInternal
            edgeBuffer.clear()
        } else {
            val returnSidedPlane =
                SidedPlane(firstEdge.endPoint, false, firstEdge.startPoint, lastEdge.endPoint)
            val returnEdge = Edge(firstEdge.startPoint, lastEdge.endPoint, returnSidedPlane, true)
            if (returnEdge.plane.isFunctionallyIdentical(lastEdge.plane) ||
                returnEdge.plane.isFunctionallyIdentical(firstEdge.plane)
            ) {
                throw TileException(
                    "Two adjacent edge planes are effectively parallel despite filtering; give up on tiling",
                )
            }
            val edges = ArrayList<Edge>(includedEdges.size)
            returnIsInternal = true

            var edge = firstEdge
            points.add(edge.startPoint)
            var k = 0
            while (true) {
                points.add(edge.endPoint)
                internalEdges.set(k++, edge.isInternal)
                edges.add(edge)
                if (edge === lastEdge) {
                    break
                }
                edge = edgeBuffer.getNext(edge)!!
            }
            edgeBuffer.replace(edges, returnEdge)
        }

        try {
            if (testPoint != null && holes != null && holes.isNotEmpty()) {
                val testPolygon =
                    GeoConvexPolygon(planetModel, points, null, internalEdges, returnIsInternal)
                if (testPolygon.isWithin(testPoint)) {
                    return null
                }
            }

            val realPolygon =
                GeoConvexPolygon(planetModel, points, holes, internalEdges, returnIsInternal)
            if (testPoint != null && (holes == null || holes.isEmpty())) {
                if (realPolygon.isWithin(testPoint)) {
                    return null
                }
            }

            rval.addShape(realPolygon)
            return true
        } catch (e: IllegalArgumentException) {
            throw TileException(e.message ?: "Failed to build convex polygon")
        }
    }

    private fun isWithin(
        point: GeoPoint,
        edgeSet: Set<Edge>,
        extension: Edge,
        returnBoundary: SidedPlane?,
    ): Boolean {
        if (!extension.plane.isWithin(point)) {
            return false
        }
        if (returnBoundary != null && !returnBoundary.isWithin(point)) {
            return false
        }
        return isWithin(point, edgeSet)
    }

    private fun isWithin(point: GeoPoint, edgeSet: Set<Edge>): Boolean {
        for (edge in edgeSet) {
            if (!edge.plane.isWithin(point)) {
                return false
            }
        }
        return true
    }

    private fun getLegalIndex(index: Int, size: Int): Int {
        var idx = index
        while (idx < 0) {
            idx += size
        }
        while (idx >= size) {
            idx -= size
        }
        return idx
    }

    // Intentionally NOT a data class: reference equality (===) distinguishes edges cleanly in Set/Map.
    private class Edge(
        val startPoint: GeoPoint,
        val endPoint: GeoPoint,
        val plane: SidedPlane,
        val isInternal: Boolean,
    )

    private class EdgeBufferIterator(
        private val edgeBuffer: EdgeBuffer,
    ) : Iterator<Edge> {
        private val firstEdge: Edge? = edgeBuffer.pickOne()
        private var currentEdge: Edge? = firstEdge

        override fun hasNext(): Boolean = currentEdge != null

        override fun next(): Edge {
            val rval = currentEdge ?: throw NoSuchElementException()
            val next = edgeBuffer.getNext(rval)
            currentEdge = if (next === firstEdge) null else next
            return rval
        }
    }

    private class EdgeBuffer(
        pointList: List<GeoPoint>,
        internalEdges: InternalEdgeSet,
        startPlaneStartIndex: Int,
        startPlaneEndIndex: Int,
        startPlane: SidedPlane,
    ) : Iterable<Edge> {
        private var oneEdge: Edge?
        private val edges = HashSet<Edge>()
        private val previousEdges = HashMap<Edge, Edge>()
        private val nextEdges = HashMap<Edge, Edge>()

        init {
            val startEdge =
                Edge(
                    pointList[startPlaneStartIndex],
                    pointList[startPlaneEndIndex],
                    startPlane,
                    internalEdges.get(startPlaneStartIndex),
                )
            var currentEdge = startEdge
            var startIndex: Int
            var endIndex = startPlaneEndIndex
            while (true) {
                if (currentEdge.endPoint === startEdge.startPoint) {
                    previousEdges[startEdge] = currentEdge
                    nextEdges[currentEdge] = startEdge
                    edges.add(startEdge)
                    break
                }

                startIndex = endIndex
                endIndex++
                if (endIndex >= pointList.size) {
                    endIndex -= pointList.size
                }
                val newPoint = pointList[endIndex]
                val isNewPointWithin = currentEdge.plane.isWithin(newPoint)
                val pointToPresent = currentEdge.startPoint

                val newPlane =
                    SidedPlane(pointToPresent, isNewPointWithin, pointList[startIndex], newPoint)
                val newEdge =
                    Edge(
                        pointList[startIndex],
                        pointList[endIndex],
                        newPlane,
                        internalEdges.get(startIndex),
                    )
                previousEdges[newEdge] = currentEdge
                nextEdges[currentEdge] = newEdge
                edges.add(newEdge)
                currentEdge = newEdge
            }
            oneEdge = startEdge
        }

        fun getPrevious(currentEdge: Edge): Edge? = previousEdges[currentEdge]

        fun getNext(currentEdge: Edge): Edge? = nextEdges[currentEdge]

        fun replace(removeList: List<Edge>, newEdge: Edge) {
            val previous = previousEdges[removeList[0]]!!
            val next = nextEdges[removeList[removeList.size - 1]]!!
            edges.add(newEdge)
            previousEdges[newEdge] = previous
            nextEdges[previous] = newEdge
            previousEdges[next] = newEdge
            nextEdges[newEdge] = next
            for (edge in removeList) {
                if (edge === oneEdge) {
                    oneEdge = newEdge
                }
                edges.remove(edge)
                previousEdges.remove(edge)
                nextEdges.remove(edge)
            }
        }

        fun clear() {
            edges.clear()
            previousEdges.clear()
            nextEdges.clear()
            oneEdge = null
        }

        fun size(): Int = edges.size

        override fun iterator(): Iterator<Edge> = EdgeBufferIterator(this)

        fun pickOne(): Edge? = oneEdge
    }

    private class SafePath(
        val previous: SafePath?,
        val lastPoint: GeoPoint,
        @Suppress("UNUSED_PARAMETER") lastPointIndex: Int,
        @Suppress("UNUSED_PARAMETER") lastPlane: Plane,
    ) {
        fun fillInList(pointList: MutableList<GeoPoint>) {
            var safePath = this
            while (safePath.previous != null) {
                pointList.add(safePath.lastPoint)
                safePath = safePath.previous
            }
            pointList.add(safePath.lastPoint)
            pointList.reverse()
        }
    }

    internal class MutableBoolean {
        var value: Boolean = false
    }

    private class TileException(msg: String) : Exception(msg)
}
