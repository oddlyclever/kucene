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
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.SortedNumericDocValuesField
import com.oddlyclever.kucene.spatial3d.geom.DistanceStyle
import com.oddlyclever.kucene.spatial3d.geom.GeoDistanceShape
import com.oddlyclever.kucene.spatial3d.geom.GeoOutsideDistance
import com.oddlyclever.kucene.spatial3d.geom.GeoPoint
import com.oddlyclever.kucene.spatial3d.geom.PlanetModel
import kotlin.jvm.JvmOverloads
import kotlin.math.min

/**
 * An indexed per-document 3D location field and factory for 21-bit packed doc-value encoding and
 * distance [SortField] builders, matching Apache Lucene's `org.apache.lucene.spatial3d.Geo3DDocValuesField`.
 */
public class Geo3DDocValuesField private constructor(
    /** Field name. */
    public val name: String,
    /** [PlanetModel] used to encode and decode 3D coordinates for this field. */
    public val planetModel: PlanetModel,
    initialValue: Long,
) {
    /** Current 64-bit packed `(x, y, z)` doc value. */
    public var encodedValue: Long = initialValue
        private set

    /**
     * Creates a new [Geo3DDocValuesField] with the specified [point] on [planetModel].
     *
     * @throws IllegalArgumentException if [point] coordinates are out of bounds for [planetModel].
     */
    @JvmOverloads
    public constructor(
        name: String,
        point: GeoPoint,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ) : this(name, planetModel, planetModel.docValueEncoder.encodePoint(point))

    /**
     * Creates a new [Geo3DDocValuesField] with the specified `(x, y, z)` coordinates on [planetModel].
     *
     * @throws IllegalArgumentException if `x`, `y`, or `z` are out of bounds for [planetModel].
     */
    @JvmOverloads
    public constructor(
        name: String,
        x: Double,
        y: Double,
        z: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ) : this(name, planetModel, planetModel.docValueEncoder.encodePoint(x, y, z))

    /**
     * Updates this field's encoded location to [point] on [planetModel].
     *
     * @throws IllegalArgumentException if [point] coordinates are out of bounds for [planetModel].
     */
    public fun setLocationValue(point: GeoPoint) {
        encodedValue = planetModel.docValueEncoder.encodePoint(point)
    }

    /**
     * Updates this field's encoded location to `(x, y, z)` on [planetModel].
     *
     * @throws IllegalArgumentException if `x`, `y`, or `z` are out of bounds for [planetModel].
     */
    public fun setLocationValue(x: Double, y: Double, z: Double) {
        encodedValue = planetModel.docValueEncoder.encodePoint(x, y, z)
    }

    /** Returns a [SortedNumericDocValuesField] holding this field's current [encodedValue]. */
    public fun toDocValuesField(): SortedNumericDocValuesField =
        SortedNumericDocValuesField(name, encodedValue)

    override fun toString(): String {
        val encoder = planetModel.docValueEncoder
        val x = encoder.decodeXValue(encodedValue)
        val y = encoder.decodeYValue(encodedValue)
        val z = encoder.decodeZValue(encodedValue)
        return "Geo3DDocValuesField <$name:$x,$y,$z>"
    }

    public companion object {
    /**
     * Create a [SortedNumericDocValuesField] named [name] encoding [point] in 21-bit packed XYZ
     * coordinates on [planetModel].
     */
    @JvmOverloads
    public fun field(
        name: String,
        point: GeoPoint,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): SortedNumericDocValuesField = SortedNumericDocValuesField(name, encodePoint(point, planetModel))

    /**
     * Create a [SortedNumericDocValuesField] named [name] encoding `(x, y, z)` in 21-bit packed
     * coordinates on [planetModel].
     */
    @JvmOverloads
    public fun field(
        name: String,
        x: Double,
        y: Double,
        z: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): SortedNumericDocValuesField = SortedNumericDocValuesField(name, encodePoint(x, y, z, planetModel))

    /**
     * Create a [SortedNumericDocValuesField] named [name] encoding geodetic [latitude] and
     * [longitude] (degrees) on [planetModel].
     */
    @JvmOverloads
    public fun fromLatLon(
        name: String,
        latitude: Double,
        longitude: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): SortedNumericDocValuesField = SortedNumericDocValuesField(name, encodePoint(latitude, longitude, planetModel))

    /**
     * Encode [point] on [planetModel] into a 64-bit doc value holding quantized 21-bit `(x, y, z)`
     * coordinates.
     */
    @JvmOverloads
    public fun encodePoint(
        point: GeoPoint,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): Long = planetModel.docValueEncoder.encodePoint(point)

    /**
     * Encode `(x, y, z)` on [planetModel] into a 64-bit doc value holding quantized 21-bit
     * coordinates.
     */
    @JvmOverloads
    public fun encodePoint(
        x: Double,
        y: Double,
        z: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): Long = planetModel.docValueEncoder.encodePoint(x, y, z)

    /**
     * Encode geodetic [latitude] and [longitude] (degrees) on [planetModel] into a 64-bit doc
     * value.
     */
    @JvmOverloads
    public fun encodePoint(
        latitude: Double,
        longitude: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): Long {
        GeoEncoding.checkLatitude(latitude)
        GeoEncoding.checkLongitude(longitude)
        val point =
            GeoPoint(planetModel, Geo3DUtil.fromDegrees(latitude), Geo3DUtil.fromDegrees(longitude))
        return planetModel.docValueEncoder.encodePoint(point)
    }

    /**
     * Create a [SortField] ordering documents by minimum inside arc distance (in meters) from the
     * circle of radius [maxRadiusMeters] centered at `(latitude, longitude)` in degrees.
     */
    @JvmOverloads
    public fun newDistanceSort(
        field: String,
        latitude: Double,
        longitude: Double,
        maxRadiusMeters: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): SortField =
        newShapeDistanceSort(
            field,
            Geo3DUtil.fromDistance(planetModel, latitude, longitude, maxRadiusMeters),
            planetModel,
        )

    /**
     * Create a [SortField] ordering documents by minimum distance (in meters) along the path
     * defined by [pathLatitudes], [pathLongitudes], and [pathWidthMeters].
     */
    @JvmOverloads
    public fun newPathSort(
        field: String,
        pathLatitudes: DoubleArray,
        pathLongitudes: DoubleArray,
        pathWidthMeters: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): SortField =
        newShapeDistanceSort(
            field,
            Geo3DUtil.fromPath(planetModel, pathLatitudes, pathLongitudes, pathWidthMeters),
            planetModel,
        )

    /**
     * Create a [SortField] ordering documents by minimum inside distance (in meters) from any
     * [GeoDistanceShape].
     */
    @JvmOverloads
    public fun newShapeDistanceSort(
        field: String,
        distanceShape: GeoDistanceShape,
        planetModel: PlanetModel = distanceShape.getPlanetModel(),
    ): SortField =
        SortField.DocValuesKey(
            field = field,
            description = "distanceShape=$distanceShape",
            reverse = false,
            missingValue = Double.POSITIVE_INFINITY,
        ) { encodedValues ->
            minimumDistanceMeters(encodedValues, planetModel, distanceShape)
        }

    /**
     * Create a [SortField] ordering documents by minimum outside distance (in meters) to a circle
     * (`0.0` for points inside the circle).
     */
    @JvmOverloads
    public fun newOutsideDistanceSort(
        field: String,
        latitude: Double,
        longitude: Double,
        maxRadiusMeters: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): SortField =
        newShapeOutsideDistanceSort(
            field,
            Geo3DUtil.fromDistance(planetModel, latitude, longitude, maxRadiusMeters),
            planetModel,
        )

    /**
     * Create a [SortField] ordering documents by minimum outside distance (in meters) to a lat/lon
     * box (`0.0` for points inside the box).
     */
    @JvmOverloads
    public fun newOutsideBoxSort(
        field: String,
        minLatitude: Double,
        maxLatitude: Double,
        minLongitude: Double,
        maxLongitude: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): SortField =
        newShapeOutsideDistanceSort(
            field,
            Geo3DUtil.fromBox(planetModel, minLatitude, maxLatitude, minLongitude, maxLongitude),
            planetModel,
        )

    /**
     * Create a [SortField] ordering documents by minimum outside distance (in meters) to core
     * [polygons] (`0.0` for points inside).
     */
    public fun newOutsidePolygonSort(
        field: String,
        planetModel: PlanetModel = PlanetModel.WGS84,
        vararg polygons: Polygon,
    ): SortField =
        newShapeOutsideDistanceSort(
            field,
            Geo3DUtil.fromPolygon(planetModel, *polygons),
            planetModel,
        )

    /**
     * Create a [SortField] ordering documents by minimum outside distance (in meters) to large core
     * [polygons] (`0.0` for points inside).
     */
    public fun newOutsideLargePolygonSort(
        field: String,
        planetModel: PlanetModel = PlanetModel.WGS84,
        vararg polygons: Polygon,
    ): SortField =
        newShapeOutsideDistanceSort(
            field,
            Geo3DUtil.fromLargePolygon(planetModel, *polygons),
            planetModel,
        )

    /**
     * Create a [SortField] ordering documents by minimum outside distance (in meters) to a geodesic
     * path (`0.0` for points inside the path).
     */
    @JvmOverloads
    public fun newOutsidePathSort(
        field: String,
        pathLatitudes: DoubleArray,
        pathLongitudes: DoubleArray,
        pathWidthMeters: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): SortField =
        newShapeOutsideDistanceSort(
            field,
            Geo3DUtil.fromPath(planetModel, pathLatitudes, pathLongitudes, pathWidthMeters),
            planetModel,
        )

    /**
     * Create a [SortField] ordering documents by minimum outside distance (in meters) from any
     * [GeoOutsideDistance] shape.
     */
    @JvmOverloads
    public fun newShapeOutsideDistanceSort(
        field: String,
        outsideShape: GeoOutsideDistance,
        planetModel: PlanetModel =
            if (outsideShape is com.oddlyclever.kucene.spatial3d.geom.PlanetObject) {
                outsideShape.getPlanetModel()
            } else {
                PlanetModel.WGS84
            },
    ): SortField =
        SortField.DocValuesKey(
            field = field,
            description = "outsideDistanceShape=$outsideShape",
            reverse = false,
            missingValue = Double.POSITIVE_INFINITY,
        ) { encodedValues ->
            minimumOutsideDistanceMeters(encodedValues, planetModel, outsideShape)
        }

    internal fun minimumDistanceMeters(
        encodedValues: LongArray,
        planetModel: PlanetModel,
        shape: GeoDistanceShape,
    ): Double {
        if (encodedValues.isEmpty()) {
            return Double.POSITIVE_INFINITY
        }
        val encoder = planetModel.docValueEncoder
        var minDist = Double.POSITIVE_INFINITY
        for (encoded in encodedValues) {
            val d =
                shape.computeDistance(
                    DistanceStyle.ARC,
                    encoder.decodeXValue(encoded),
                    encoder.decodeYValue(encoded),
                    encoder.decodeZValue(encoded),
                )
            minDist = min(minDist, d)
        }
        return minDist * planetModel.meanRadius
    }

    internal fun minimumOutsideDistanceMeters(
        encodedValues: LongArray,
        planetModel: PlanetModel,
        shape: GeoOutsideDistance,
    ): Double {
        if (encodedValues.isEmpty()) {
            return Double.POSITIVE_INFINITY
        }
        val encoder = planetModel.docValueEncoder
        var minDist = Double.POSITIVE_INFINITY
        for (encoded in encodedValues) {
            val d =
                shape.computeOutsideDistance(
                    DistanceStyle.ARC,
                    encoder.decodeXValue(encoded),
                    encoder.decodeYValue(encoded),
                    encoder.decodeZValue(encoded),
                )
            minDist = min(minDist, d)
        }
        return minDist * planetModel.meanRadius
    }
    }
}
