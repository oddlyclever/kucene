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
import kotlin.math.min

/**
 * Interface marking a Geo3D polygon area shape.
 */
public interface GeoPolygon : GeoAreaShape

/**
 * Shared base class for [GeoPolygon] implementations.
 */
public abstract class GeoBasePolygon(planetModel: PlanetModel) :
    GeoBaseAreaShape(planetModel), GeoPolygon

/**
 * Factory for creating [GeoS2Shape] quadrilateral polygons.
 */
public object GeoS2ShapeFactory {
    /**
     * Create a convex quadrilateral [GeoPolygon] from four CCW surface points `[point1..point4]`
     * on [planetModel].
     */
    public fun makeGeoS2Shape(
        planetModel: PlanetModel,
        point1: GeoPoint,
        point2: GeoPoint,
        point3: GeoPoint,
        point4: GeoPoint,
    ): GeoPolygon = GeoS2Shape(planetModel, point1, point2, point3, point4)
}

/**
 * Fast quadrilateral polygon representing an S2 geometry cell given 4 CCW points.
 */
internal class GeoS2Shape(
    planetModel: PlanetModel,
    private val point1: GeoPoint,
    private val point2: GeoPoint,
    private val point3: GeoPoint,
    private val point4: GeoPoint,
) : GeoBasePolygon(planetModel) {
    private val plane1: SidedPlane = SidedPlane(point4, point1, point2)
    private val plane2: SidedPlane = SidedPlane(point1, point2, point3)
    private val plane3: SidedPlane = SidedPlane(point2, point3, point4)
    private val plane4: SidedPlane = SidedPlane(point3, point4, point1)
    private val plane1Points: Array<GeoPoint> = arrayOf(point1, point2)
    private val plane2Points: Array<GeoPoint> = arrayOf(point2, point3)
    private val plane3Points: Array<GeoPoint> = arrayOf(point3, point4)
    private val plane4Points: Array<GeoPoint> = arrayOf(point4, point1)
    private val edgePoints: Array<GeoPoint> = arrayOf(point1)

    override fun isWithin(x: Double, y: Double, z: Double): Boolean =
        plane1.isWithin(x, y, z) &&
            plane2.isWithin(x, y, z) &&
            plane3.isWithin(x, y, z) &&
            plane4.isWithin(x, y, z)

    override fun getEdgePoints(): Array<GeoPoint> = edgePoints

    override fun intersects(
        plane: Plane,
        notablePoints: Array<GeoPoint>,
        vararg bounds: Membership,
    ): Boolean =
        plane.intersects(planetModel, plane1, notablePoints, plane1Points, bounds, plane2, plane4) ||
            plane.intersects(planetModel, plane2, notablePoints, plane2Points, bounds, plane3, plane1) ||
            plane.intersects(planetModel, plane3, notablePoints, plane3Points, bounds, plane4, plane2) ||
            plane.intersects(planetModel, plane4, notablePoints, plane4Points, bounds, plane1, plane3)

    override fun intersects(geoShape: GeoShape): Boolean =
        geoShape.intersects(plane1, plane1Points, plane2, plane4) ||
            geoShape.intersects(plane2, plane2Points, plane3, plane1) ||
            geoShape.intersects(plane3, plane3Points, plane4, plane2) ||
            geoShape.intersects(plane4, plane4Points, plane1, plane3)

    override fun getBounds(bounds: Bounds) {
        super.getBounds(bounds)
        bounds
            .addPlane(planetModel, plane1, plane2, plane4)
            .addPlane(planetModel, plane2, plane3, plane1)
            .addPlane(planetModel, plane3, plane4, plane2)
            .addPlane(planetModel, plane4, plane1, plane3)
            .addPoint(point1)
            .addPoint(point2)
            .addPoint(point3)
            .addPoint(point4)
    }

    override fun outsideDistance(
        distanceStyle: DistanceStyle,
        x: Double,
        y: Double,
        z: Double,
    ): Double {
        val planeDist1 = distanceStyle.computeDistance(planetModel, plane1, x, y, z, plane2, plane4)
        val planeDist2 = distanceStyle.computeDistance(planetModel, plane2, x, y, z, plane3, plane1)
        val planeDist3 = distanceStyle.computeDistance(planetModel, plane3, x, y, z, plane4, plane2)
        val planeDist4 = distanceStyle.computeDistance(planetModel, plane4, x, y, z, plane1, plane3)
        val pointDist1 = distanceStyle.computeDistance(point1, x, y, z)
        val pointDist2 = distanceStyle.computeDistance(point2, x, y, z)
        val pointDist3 = distanceStyle.computeDistance(point3, x, y, z)
        val pointDist4 = distanceStyle.computeDistance(point4, x, y, z)
        return min(
            min(min(planeDist1, planeDist2), min(planeDist3, planeDist4)),
            min(min(pointDist1, pointDist2), min(pointDist3, pointDist4)),
        )
    }

    override fun equals(other: Any?): Boolean {
        if (other !is GeoS2Shape) return false
        return super.equals(other) &&
            other.point1 == point1 &&
            other.point2 == point2 &&
            other.point3 == point3 &&
            other.point4 == point4
    }

    override fun hashCode(): Int {
        var result = super.hashCode()
        result = 31 * result + point1.hashCode()
        result = 31 * result + point2.hashCode()
        result = 31 * result + point3.hashCode()
        result = 31 * result + point4.hashCode()
        return result
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeObject(output, point1)
        SerializableObject.writeObject(output, point2)
        SerializableObject.writeObject(output, point3)
        SerializableObject.writeObject(output, point4)
    }

    override fun toString(): String =
        "GeoS2Shape: {planetmodel=$planetModel, point1=$point1, point2=$point2, point3=$point3, point4=$point4}"
}
