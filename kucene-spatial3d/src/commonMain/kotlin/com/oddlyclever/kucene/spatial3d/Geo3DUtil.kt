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
package com.oddlyclever.kucene.spatial3d

import com.oddlyclever.kucene.GeoEncoding
import com.oddlyclever.kucene.Polygon
import com.oddlyclever.kucene.spatial3d.geom.GeoBBox
import com.oddlyclever.kucene.spatial3d.geom.GeoBBoxFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoCircle
import com.oddlyclever.kucene.spatial3d.geom.GeoCircleFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoCompositePolygon
import com.oddlyclever.kucene.spatial3d.geom.GeoPath
import com.oddlyclever.kucene.spatial3d.geom.GeoPathFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoPoint
import com.oddlyclever.kucene.spatial3d.geom.GeoPolygon
import com.oddlyclever.kucene.spatial3d.geom.GeoPolygonFactory
import com.oddlyclever.kucene.spatial3d.geom.PlanetModel
import kotlin.math.PI
import kotlin.math.nextDown

/**
 * Spatial3D conversion and quantization helpers matching Apache Lucene's `Geo3DUtil`.
 */
internal object Geo3DUtil {
    private const val RADIANS_PER_DEGREE: Double = PI / 180.0

    /** Return smallest double that encodes to quantized integer [x] on [planetModel]. */
    fun decodeValueFloor(x: Int, planetModel: PlanetModel): Double {
        if (x == planetModel.MIN_ENCODED_VALUE) {
            return -planetModel.MAX_VALUE
        }
        return x * planetModel.DECODE
    }

    /** Return largest double that encodes to quantized integer [x] on [planetModel]. */
    fun decodeValueCeil(x: Int, planetModel: PlanetModel): Double {
        if (x == planetModel.MAX_ENCODED_VALUE) {
            return planetModel.MAX_VALUE
        }
        return ((x + 1) * planetModel.DECODE).nextDown()
    }

    /** Convert [degrees] to radians. */
    fun fromDegrees(degrees: Double): Double = degrees * RADIANS_PER_DEGREE

    /** Convert core [Polygon] instances to a tiled [GeoPolygon] on [planetModel]. */
    fun fromPolygon(planetModel: PlanetModel, vararg polygons: Polygon): GeoPolygon {
        require(polygons.isNotEmpty()) { "need at least one polygon" }
        return if (polygons.size == 1) {
            fromSinglePolygon(planetModel, polygons[0]) ?: GeoCompositePolygon(planetModel)
        } else {
            GeoCompositePolygon(planetModel).apply {
                for (p in polygons) {
                    fromSinglePolygon(planetModel, p)?.let { addShape(it) }
                }
            }
        }
    }

    /** Convert core [Polygon] instances to a large complex [GeoPolygon] on [planetModel]. */
    fun fromLargePolygon(planetModel: PlanetModel, vararg polygons: Polygon): GeoPolygon {
        require(polygons.isNotEmpty()) { "need at least one polygon" }
        return GeoPolygonFactory.makeLargeGeoPolygon(
            planetModel,
            convertToDescription(planetModel, polygons),
        )
    }

    /** Convert geodetic path coordinates and meter width to a [GeoPath] on [planetModel]. */
    fun fromPath(
        planetModel: PlanetModel,
        pathLatitudes: DoubleArray,
        pathLongitudes: DoubleArray,
        pathWidthMeters: Double,
    ): GeoPath {
        require(pathLatitudes.size == pathLongitudes.size) {
            "same number of latitudes and longitudes required"
        }
        val points = Array(pathLatitudes.size) { i ->
            val latitude = pathLatitudes[i]
            val longitude = pathLongitudes[i]
            GeoEncoding.checkLatitude(latitude)
            GeoEncoding.checkLongitude(longitude)
            GeoPoint(planetModel, fromDegrees(latitude), fromDegrees(longitude))
        }
        val radiusRadians = pathWidthMeters / (planetModel.meanRadius * planetModel.xyScaling)
        return GeoPathFactory.makeGeoPath(planetModel, radiusRadians, points)
    }

    /** Convert center lat/lon (degrees) and [radiusMeters] to a [GeoCircle] on [planetModel]. */
    fun fromDistance(
        planetModel: PlanetModel,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
    ): GeoCircle {
        GeoEncoding.checkLatitude(latitude)
        GeoEncoding.checkLongitude(longitude)
        val radiusRadians = radiusMeters / planetModel.meanRadius
        return GeoCircleFactory.makeGeoCircle(
            planetModel,
            fromDegrees(latitude),
            fromDegrees(longitude),
            radiusRadians,
        )
    }

    /** Convert lat/lon box bounds (degrees) to a [GeoBBox] on [planetModel]. */
    fun fromBox(
        planetModel: PlanetModel,
        minLatitude: Double,
        maxLatitude: Double,
        minLongitude: Double,
        maxLongitude: Double,
    ): GeoBBox {
        GeoEncoding.checkLatitude(minLatitude)
        GeoEncoding.checkLongitude(minLongitude)
        GeoEncoding.checkLatitude(maxLatitude)
        GeoEncoding.checkLongitude(maxLongitude)
        return GeoBBoxFactory.makeGeoBBox(
            planetModel,
            fromDegrees(maxLatitude),
            fromDegrees(minLatitude),
            fromDegrees(minLongitude),
            fromDegrees(maxLongitude),
        )
    }

    private fun fromSinglePolygon(planetModel: PlanetModel, polygon: Polygon): GeoPolygon? {
        val holes = ArrayList<GeoPolygon>(polygon.holes.size)
        for (hole in polygon.holes) {
            fromSinglePolygon(planetModel, hole)?.let { holes.add(it) }
        }
        val polyLats = polygon.lats
        val polyLons = polygon.lons
        val points = ArrayList<GeoPoint>(polyLats.size - 1)
        for (index in polyLats.size - 2 downTo 0) {
            points.add(GeoPoint(planetModel, fromDegrees(polyLats[index]), fromDegrees(polyLons[index])))
        }
        return GeoPolygonFactory.makeGeoPolygon(planetModel, points, holes)
    }

    private fun convertToDescription(
        planetModel: PlanetModel,
        polygons: Array<out Polygon>,
    ): List<GeoPolygonFactory.PolygonDescription> {
        val descriptions = ArrayList<GeoPolygonFactory.PolygonDescription>(polygons.size)
        for (polygon in polygons) {
            val holes = convertToDescription(planetModel, polygon.holes.toTypedArray())
            val polyLats = polygon.lats
            val polyLons = polygon.lons
            val points = ArrayList<GeoPoint>(polyLats.size - 1)
            for (index in polyLats.size - 2 downTo 0) {
                points.add(
                    GeoPoint(planetModel, fromDegrees(polyLats[index]), fromDegrees(polyLons[index])),
                )
            }
            descriptions.add(GeoPolygonFactory.PolygonDescription(points, holes))
        }
        return descriptions
    }
}
