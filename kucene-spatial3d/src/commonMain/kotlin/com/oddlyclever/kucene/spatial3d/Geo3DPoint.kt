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
import com.oddlyclever.kucene.PackedPointField
import com.oddlyclever.kucene.PointPredicateQuery
import com.oddlyclever.kucene.Polygon
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.spatial3d.geom.GeoPoint
import com.oddlyclever.kucene.spatial3d.geom.GeoShape
import com.oddlyclever.kucene.spatial3d.geom.PlanetModel
import com.oddlyclever.kucene.spatial3d.geom.XYZBounds
import kotlin.jvm.JvmOverloads

/**
 * 3D geocentric point encoding, decoding, and shape-query builders matching Apache Lucene's
 * `Geo3DPoint`.
 */
public object Geo3DPoint {
    /** Number of indexed dimensions (`x`, `y`, `z`). */
    public const val NUM_DIMS: Int = 3

    /** Bytes per encoded coordinate dimension (32-bit sortable int). */
    public const val BYTES_PER_DIM: Int = 4

    /** Total packed byte length of an encoded 3D point. */
    public const val PACKED_BYTES: Int = NUM_DIMS * BYTES_PER_DIM

    /**
     * Create a 3D packed point [PackedPointField] named [name] at geodetic [latitude] and
     * [longitude] (degrees) on [planetModel].
     */
    @JvmOverloads
    public fun field(
        name: String,
        latitude: Double,
        longitude: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): PackedPointField = PackedPointField(name, packPoint(planetModel, latitude, longitude), BYTES_PER_DIM)

    /**
     * Create a 3D packed point [PackedPointField] named [name] at Cartesian surface coordinates
     * `(x, y, z)` on [planetModel].
     */
    @JvmOverloads
    public fun field(
        name: String,
        x: Double,
        y: Double,
        z: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): PackedPointField = PackedPointField(name, packPoint(planetModel, x, y, z), BYTES_PER_DIM)

    /**
     * Create a 3D packed point [PackedPointField] named [name] at [point] on [planetModel].
     */
    @JvmOverloads
    public fun field(
        name: String,
        point: GeoPoint,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): PackedPointField = PackedPointField(name, packPoint(planetModel, point.x, point.y, point.z), BYTES_PER_DIM)

    /**
     * Encode a single coordinate [value] on [planetModel] as 4 big-endian sortable bytes into
     * [bytes] starting at [offset].
     */
    public fun encodeDimension(
        value: Double,
        bytes: ByteArray,
        offset: Int,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ) {
        val sortable = planetModel.encodeValue(value) xor Int.MIN_VALUE
        bytes[offset] = (sortable ushr 24).toByte()
        bytes[offset + 1] = (sortable ushr 16).toByte()
        bytes[offset + 2] = (sortable ushr 8).toByte()
        bytes[offset + 3] = sortable.toByte()
    }

    /**
     * Decode a single 4-byte sortable coordinate on [planetModel] from [value] starting at
     * [offset].
     */
    public fun decodeDimension(
        value: ByteArray,
        offset: Int,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): Double {
        val sortable =
            ((value[offset].toInt() and 0xFF) shl 24) or
                ((value[offset + 1].toInt() and 0xFF) shl 16) or
                ((value[offset + 2].toInt() and 0xFF) shl 8) or
                (value[offset + 3].toInt() and 0xFF)
        return planetModel.decodeValue(sortable xor Int.MIN_VALUE)
    }

    /**
     * Pack planet-surface Cartesian coordinates `(x, y, z)` on [planetModel] into a 12-byte
     * sortable point array.
     */
    @JvmOverloads
    public fun packPoint(
        planetModel: PlanetModel = PlanetModel.WGS84,
        x: Double,
        y: Double,
        z: Double,
    ): ByteArray {
        val bytes = ByteArray(PACKED_BYTES)
        encodeDimension(x, bytes, 0, planetModel)
        encodeDimension(y, bytes, BYTES_PER_DIM, planetModel)
        encodeDimension(z, bytes, 2 * BYTES_PER_DIM, planetModel)
        return bytes
    }

    /**
     * Pack geodetic [latitude] and [longitude] (degrees) on [planetModel] into a 12-byte
     * sortable point array.
     */
    @JvmOverloads
    public fun packPoint(
        planetModel: PlanetModel = PlanetModel.WGS84,
        latitude: Double,
        longitude: Double,
    ): ByteArray {
        GeoEncoding.checkLatitude(latitude)
        GeoEncoding.checkLongitude(longitude)
        val point =
            GeoPoint(planetModel, Geo3DUtil.fromDegrees(latitude), Geo3DUtil.fromDegrees(longitude))
        return packPoint(planetModel, point.x, point.y, point.z)
    }

    /**
     * Create a query matching indexed 3D points in [field] inside [shape].
     */
    public fun newShapeQuery(field: String, shape: GeoShape): Query {
        val matcher = PointInShapeMatcher(shape)
        return PointPredicateQuery(field, "Geo3DShape:$shape") { packed -> matcher.matches(packed) }
    }

    /**
     * Create a query matching points in [field] within [radiusMeters] of `(latitude, longitude)`
     * in degrees on [planetModel].
     */
    @JvmOverloads
    public fun newDistanceQuery(
        field: String,
        planetModel: PlanetModel = PlanetModel.WGS84,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
    ): Query = newShapeQuery(field, Geo3DUtil.fromDistance(planetModel, latitude, longitude, radiusMeters))

    /**
     * Create a query matching points in [field] within the latitude/longitude box (degrees) on
     * [planetModel].
     */
    @JvmOverloads
    public fun newBoxQuery(
        field: String,
        planetModel: PlanetModel = PlanetModel.WGS84,
        minLatitude: Double,
        maxLatitude: Double,
        minLongitude: Double,
        maxLongitude: Double,
    ): Query =
        newShapeQuery(
            field,
            Geo3DUtil.fromBox(planetModel, minLatitude, maxLatitude, minLongitude, maxLongitude),
        )

    /**
     * Create a query matching points in [field] inside one or more core [polygons] on
     * [planetModel].
     */
    public fun newPolygonQuery(
        field: String,
        planetModel: PlanetModel = PlanetModel.WGS84,
        vararg polygons: Polygon,
    ): Query = newShapeQuery(field, Geo3DUtil.fromPolygon(planetModel, *polygons))

    /**
     * Create a query matching points in [field] inside large/complex core [polygons] on
     * [planetModel].
     */
    public fun newLargePolygonQuery(
        field: String,
        planetModel: PlanetModel = PlanetModel.WGS84,
        vararg polygons: Polygon,
    ): Query = newShapeQuery(field, Geo3DUtil.fromLargePolygon(planetModel, *polygons))

    /**
     * Create a query matching points in [field] within [pathWidthMeters] of the geodesic path
     * given by [pathLatitudes] and [pathLongitudes] (degrees) on [planetModel].
     */
    @JvmOverloads
    public fun newPathQuery(
        field: String,
        pathLatitudes: DoubleArray,
        pathLongitudes: DoubleArray,
        pathWidthMeters: Double,
        planetModel: PlanetModel = PlanetModel.WGS84,
    ): Query =
        newShapeQuery(
            field,
            Geo3DUtil.fromPath(planetModel, pathLatitudes, pathLongitudes, pathWidthMeters),
        )

    /**
     * Packed-point predicate matching Lucene's `PointInShapeIntersectVisitor.visit`.
     */
    internal class PointInShapeMatcher(
        private val shape: GeoShape,
    ) {
        private val planetModel: PlanetModel = shape.getPlanetModel()
        private val minimumX: Double
        private val maximumX: Double
        private val minimumY: Double
        private val maximumY: Double
        private val minimumZ: Double
        private val maximumZ: Double
        private val isEmpty: Boolean

        init {
            val bounds = XYZBounds().also { shape.getBounds(it) }
            val minX = bounds.getMinimumX()
            val maxX = bounds.getMaximumX()
            val minY = bounds.getMinimumY()
            val maxY = bounds.getMaximumY()
            val minZ = bounds.getMinimumZ()
            val maxZ = bounds.getMaximumZ()
            if (minX == null || maxX == null || minY == null || maxY == null || minZ == null || maxZ == null) {
                isEmpty = true
                minimumX = 0.0
                maximumX = 0.0
                minimumY = 0.0
                maximumY = 0.0
                minimumZ = 0.0
                maximumZ = 0.0
            } else {
                isEmpty = false
                val encoder = planetModel.docValueEncoder
                minimumX = encoder.roundDownX(minX)
                maximumX = encoder.roundUpX(maxX)
                minimumY = encoder.roundDownY(minY)
                maximumY = encoder.roundUpY(maxY)
                minimumZ = encoder.roundDownZ(minZ)
                maximumZ = encoder.roundUpZ(maxZ)
            }
        }

        fun matches(packedValue: ByteArray): Boolean {
            if (isEmpty || packedValue.size != PACKED_BYTES) {
                return false
            }
            val x = decodeDimension(packedValue, 0, planetModel)
            val y = decodeDimension(packedValue, BYTES_PER_DIM, planetModel)
            val z = decodeDimension(packedValue, 2 * BYTES_PER_DIM, planetModel)
            return x >= minimumX &&
                x <= maximumX &&
                y >= minimumY &&
                y <= maximumY &&
                z >= minimumZ &&
                z <= maximumZ &&
                shape.isWithin(x, y, z)
        }
    }
}
