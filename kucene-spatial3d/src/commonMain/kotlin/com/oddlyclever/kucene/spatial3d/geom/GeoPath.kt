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

/**
 * Interface describing a path across the planet surface with optional half-width corridor.
 */
public interface GeoPath : GeoDistanceShape {
    /**
     * Compute the nearest path distance to [point], measuring distance along the path to the
     * nearest point on the path without adding perpendicular distance from the path center.
     */
    public fun computeNearestDistance(
        distanceStyle: DistanceStyle,
        point: GeoPoint,
    ): Double = computeNearestDistance(distanceStyle, point.x, point.y, point.z)

    /**
     * Compute the nearest path distance to `(x, y, z)`, measuring distance along the path to the
     * nearest point on the path without adding perpendicular distance from the path center.
     */
    public fun computeNearestDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double

    /**
     * Compute the shortest distance from the path center to [point].
     */
    public fun computePathCenterDistance(
        distanceStyle: DistanceStyle,
        point: GeoPoint,
    ): Double = computePathCenterDistance(distanceStyle, point.x, point.y, point.z)

    /**
     * Compute the shortest distance from the path center to `(x, y, z)`.
     */
    public fun computePathCenterDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double
}

/**
 * Base class for [GeoPath] implementations built on [GeoBaseDistanceShape].
 */
public abstract class GeoBasePath(
    planetModel: PlanetModel,
) : GeoBaseDistanceShape(planetModel), GeoPath

/**
 * Factory for constructing [GeoPath] instances from path vertices and an angular half-width.
 */
public object GeoPathFactory {
    /**
     * Create a [GeoPath] on [planetModel] with half-width [maxCutoffAngle] (radians) through
     * [pathPoints], collapsing consecutive numerically identical points.
     */
    public fun makeGeoPath(
        planetModel: PlanetModel,
        maxCutoffAngle: Double,
        pathPoints: Array<out GeoPoint>,
    ): GeoPath {
        val filtered = filterPoints(pathPoints)
        if (maxCutoffAngle < Vector.MINIMUM_ANGULAR_RESOLUTION) {
            return GeoDegeneratePath(planetModel, filtered)
        }
        return GeoStandardPath(planetModel, maxCutoffAngle, filtered)
    }

    /**
     * Create a [GeoPath] on [planetModel] with half-width [maxCutoffAngle] (radians) through
     * [pathPoints], collapsing consecutive numerically identical points.
     */
    public fun makeGeoPath(
        planetModel: PlanetModel,
        maxCutoffAngle: Double,
        pathPoints: List<GeoPoint>,
    ): GeoPath = makeGeoPath(planetModel, maxCutoffAngle, pathPoints.toTypedArray())

    private fun filterPoints(pathPoints: Array<out GeoPoint>): Array<GeoPoint> {
        if (pathPoints.isEmpty()) {
            return emptyArray()
        }
        val noIdenticalPoints = ArrayList<GeoPoint>(pathPoints.size)
        for (i in 0 until pathPoints.size - 1) {
            if (!pathPoints[i].isNumericallyIdentical(pathPoints[i + 1])) {
                noIdenticalPoints.add(pathPoints[i])
            }
        }
        noIdenticalPoints.add(pathPoints[pathPoints.size - 1])
        return noIdenticalPoints.toTypedArray()
    }
}
