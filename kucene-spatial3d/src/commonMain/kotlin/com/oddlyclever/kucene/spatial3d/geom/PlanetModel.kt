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
import kotlin.jvm.JvmField
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.nextDown
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Holds mathematical constants and ellipsoid surface helpers associated with the model of a planet.
 */
public class PlanetModel(
    /** Semi-major axis. */
    @JvmField public val a: Double,
    /** Semi-minor axis. */
    @JvmField public val b: Double,
) : SerializableObject {
    /** Mean radius computed as `(2a + b) / 3`. */
    @JvmField public val meanRadius: Double = (2.0 * a + b) / 3.0

    /** Scaling factor along the equatorial X/Y axes. */
    @JvmField public val xyScaling: Double = a / meanRadius

    /** Scaling factor along the polar Z axis. */
    @JvmField public val zScaling: Double = b / meanRadius

    /** Mean scale across the three axes. */
    @JvmField public val scale: Double = (2.0 * xyScaling + zScaling) / 3.0

    /** Inverse of [xyScaling]. */
    @JvmField public val inverseXYScaling: Double = 1.0 / xyScaling

    /** Inverse of [zScaling]. */
    @JvmField public val inverseZScaling: Double = 1.0 / zScaling

    /** Scaled flattening factor `(xyScaling - zScaling) / xyScaling`. */
    @JvmField public val scaledFlattening: Double = (xyScaling - zScaling) * inverseXYScaling

    /** Second eccentricity squared ratio `(xyScaling^2 - zScaling^2) / zScaling^2`. */
    @JvmField public val squareRatio: Double =
        (xyScaling * xyScaling - zScaling * zScaling) / (zScaling * zScaling)

    /** Square of [inverseXYScaling]. */
    @JvmField public val inverseXYScalingSquared: Double = inverseXYScaling * inverseXYScaling

    /** Square of [inverseZScaling]. */
    @JvmField public val inverseZScalingSquared: Double = inverseZScaling * inverseZScaling

    /** Inverse of [scale]. */
    @JvmField public val inverseScale: Double = 1.0 / scale

    /** North pole on this planet ellipsoid. */
    @JvmField public val NORTH_POLE: GeoPoint =
        GeoPoint(zScaling, 0.0, 0.0, 1.0, PI * 0.5, 0.0)

    /** South pole on this planet ellipsoid. */
    @JvmField public val SOUTH_POLE: GeoPoint =
        GeoPoint(zScaling, 0.0, 0.0, -1.0, -PI * 0.5, 0.0)

    /** Minimum X equatorial pole on this planet ellipsoid. */
    @JvmField public val MIN_X_POLE: GeoPoint =
        GeoPoint(xyScaling, -1.0, 0.0, 0.0, 0.0, -PI)

    /** Maximum X equatorial pole on this planet ellipsoid. */
    @JvmField public val MAX_X_POLE: GeoPoint =
        GeoPoint(xyScaling, 1.0, 0.0, 0.0, 0.0, 0.0)

    /** Minimum Y equatorial pole on this planet ellipsoid. */
    @JvmField public val MIN_Y_POLE: GeoPoint =
        GeoPoint(xyScaling, 0.0, -1.0, 0.0, 0.0, -PI * 0.5)

    /** Maximum Y equatorial pole on this planet ellipsoid. */
    @JvmField public val MAX_Y_POLE: GeoPoint =
        GeoPoint(xyScaling, 0.0, 1.0, 0.0, 0.0, PI * 0.5)

    /** Minimum surface distance between opposite poles. */
    @JvmField public val minimumPoleDistance: Double =
        min(surfaceDistance(NORTH_POLE, SOUTH_POLE), surfaceDistance(MIN_X_POLE, MAX_X_POLE))

    /** Maximum coordinate magnitude for this planet model. */
    @JvmField public val MAX_VALUE: Double = getMaximumMagnitude()

    private val MUL: Double = (1L shl BITS) / (2.0 * MAX_VALUE)

    /** Scalar multiplier used to decode an integer back into double coordinate space. */
    @JvmField public val DECODE: Double = getNextSafeDouble(1.0 / MUL)

    /** Minimum encoded integer value. */
    @JvmField public val MIN_ENCODED_VALUE: Int = encodeValue(-MAX_VALUE)

    /** Maximum encoded integer value. */
    @JvmField public val MAX_ENCODED_VALUE: Int = encodeValue(MAX_VALUE)

    /** Encoder/decoder for 21-bit packed doc values on this planet model. */
    @JvmField public val docValueEncoder: DocValueEncoder = DocValueEncoder(this)

    /**
     * Return `true` if this planet model describes a sphere.
     */
    public fun isSphere(): Boolean = xyScaling == zScaling

    /**
     * Find the minimum magnitude of all points on the ellipsoid.
     */
    public fun getMinimumMagnitude(): Double = min(xyScaling, zScaling)

    /**
     * Find the maximum magnitude of all points on the ellipsoid.
     */
    public fun getMaximumMagnitude(): Double = max(xyScaling, zScaling)

    /**
     * Find the minimum X coordinate value on this planet.
     */
    public fun getMinimumXValue(): Double = -xyScaling

    /**
     * Find the maximum X coordinate value on this planet.
     */
    public fun getMaximumXValue(): Double = xyScaling

    /**
     * Find the minimum Y coordinate value on this planet.
     */
    public fun getMinimumYValue(): Double = -xyScaling

    /**
     * Find the maximum Y coordinate value on this planet.
     */
    public fun getMaximumYValue(): Double = xyScaling

    /**
     * Find the minimum Z coordinate value on this planet.
     */
    public fun getMinimumZValue(): Double = -zScaling

    /**
     * Find the maximum Z coordinate value on this planet.
     */
    public fun getMaximumZValue(): Double = zScaling

    /**
     * Return the calculated mean radius in the units of [a] and [b].
     */
    public fun getMeanRadius(): Double = meanRadius

    /**
     * Encode a coordinate [x] from double space into 32-bit sortable integer space.
     */
    public fun encodeValue(x: Double): Int {
        var value = x
        val maxMag = getMaximumMagnitude()
        if (value > maxMag) {
            throw IllegalArgumentException(
                "value=$value is out-of-bounds (greater than planetMax=$maxMag)",
            )
        }
        if (value == maxMag) {
            value = value.nextDown()
        }
        if (value < -maxMag) {
            throw IllegalArgumentException(
                "value=$value is out-of-bounds (less than than -planetMax=${-maxMag})",
            )
        }
        val result = floor(value / DECODE).toLong()
        return result.toInt()
    }

    /**
     * Decode an integer [x] back into double coordinate space according to this planet model.
     */
    public fun decodeValue(x: Int): Double = when (x) {
        MIN_ENCODED_VALUE -> -MAX_VALUE
        MAX_ENCODED_VALUE -> MAX_VALUE
        else -> (x + 0.5) * DECODE
    }

    /**
     * Return the [DocValueEncoder] used to encode/decode packed 64-bit Geo3D doc values.
     */
    public fun getDocValueEncoder(): DocValueEncoder = docValueEncoder

    /**
     * Return `true` if [v] lies on the planet surface within [Vector.MINIMUM_RESOLUTION].
     */
    public fun pointOnSurface(v: Vector): Boolean = pointOnSurface(v.x, v.y, v.z)

    /**
     * Return `true` if `(x, y, z)` lies on the planet surface within [Vector.MINIMUM_RESOLUTION].
     */
    public fun pointOnSurface(x: Double, y: Double, z: Double): Boolean =
        abs(
            x * x * inverseXYScaling * inverseXYScaling +
                y * y * inverseXYScaling * inverseXYScaling +
                z * z * inverseZScaling * inverseZScaling - 1.0,
        ) < Vector.MINIMUM_RESOLUTION

    /**
     * Return `true` if [v] lies outside the planet surface beyond [Vector.MINIMUM_RESOLUTION].
     */
    public fun pointOutside(v: Vector): Boolean = pointOutside(v.x, v.y, v.z)

    /**
     * Return `true` if `(x, y, z)` lies outside the planet surface beyond [Vector.MINIMUM_RESOLUTION].
     */
    public fun pointOutside(x: Double, y: Double, z: Double): Boolean =
        (x * x + y * y) * inverseXYScaling * inverseXYScaling +
            z * z * inverseZScaling * inverseZScaling - 1.0 > Vector.MINIMUM_RESOLUTION

    /**
     * Project [vector] radially onto the surface of this planet model.
     */
    public fun createSurfacePoint(vector: Vector): GeoPoint =
        createSurfacePoint(vector.x, vector.y, vector.z)

    /**
     * Project `(x, y, z)` radially onto the surface of this planet model.
     */
    public fun createSurfacePoint(x: Double, y: Double, z: Double): GeoPoint {
        val t = sqrt(
            1.0 / (
                x * x * inverseXYScalingSquared +
                    y * y * inverseXYScalingSquared +
                    z * z * inverseZScalingSquared
                ),
        )
        return GeoPoint(t * x, t * y, t * z)
    }

    /**
     * Compute a surface [GeoPoint] halfway between [pt1] and [pt2], or `null` if undefined.
     */
    public fun bisection(pt1: GeoPoint, pt2: GeoPoint): GeoPoint? {
        val a0 = (pt1.x + pt2.x) * 0.5
        val b0 = (pt1.y + pt2.y) * 0.5
        val c0 = (pt1.z + pt2.z) * 0.5

        val denom =
            inverseXYScalingSquared * a0 * a0 +
                inverseXYScalingSquared * b0 * b0 +
                inverseZScalingSquared * c0 * c0

        if (denom < Vector.MINIMUM_RESOLUTION) {
            return null
        }

        val t = sqrt(1.0 / denom)
        return GeoPoint(t * a0, t * b0, t * c0)
    }

    /**
     * Compute Vincenty ellipsoidal surface distance between [pt1] and [pt2] in adjusted radians
     * (multiply by [meanRadius] for surface length in meters).
     */
    public fun surfaceDistance(pt1: GeoPoint, pt2: GeoPoint): Double {
        val l = pt2.getLongitude() - pt1.getLongitude()
        val u1 = atan((1.0 - scaledFlattening) * tan(pt1.getLatitude()))
        val u2 = atan((1.0 - scaledFlattening) * tan(pt2.getLatitude()))

        val sinU1 = sin(u1)
        val cosU1 = cos(u1)
        val sinU2 = sin(u2)
        val cosU2 = cos(u2)

        val dCosU1CosU2 = cosU1 * cosU2
        val dCosU1SinU2 = cosU1 * sinU2
        val dSinU1SinU2 = sinU1 * sinU2
        val dSinU1CosU2 = sinU1 * cosU2

        var lambda = l
        var lambdaP: Double
        var iterLimit = 0
        var cosSqAlpha: Double
        var sinSigma: Double
        var cos2SigmaM: Double
        var cosSigma: Double
        var sigma: Double
        var sinAlpha: Double
        var cTerm: Double

        do {
            val sinLambda = sin(lambda)
            val cosLambda = cos(lambda)
            val termB = dCosU1SinU2 - dSinU1CosU2 * cosLambda
            sinSigma = sqrt((cosU2 * sinLambda) * (cosU2 * sinLambda) + termB * termB)

            if (sinSigma == 0.0) {
                return 0.0
            }
            cosSigma = dSinU1SinU2 + dCosU1CosU2 * cosLambda
            sigma = atan2(sinSigma, cosSigma)
            sinAlpha = dCosU1CosU2 * sinLambda / sinSigma
            cosSqAlpha = 1.0 - sinAlpha * sinAlpha
            cos2SigmaM = cosSigma - 2.0 * dSinU1SinU2 / cosSqAlpha

            if (cos2SigmaM.isNaN()) {
                cos2SigmaM = 0.0
            }
            cTerm = scaledFlattening / 16.0 * cosSqAlpha *
                (4.0 + scaledFlattening * (4.0 - 3.0 * cosSqAlpha))
            lambdaP = lambda
            lambda = l + (1.0 - cTerm) * scaledFlattening * sinAlpha *
                (sigma + cTerm * sinSigma * (cos2SigmaM + cTerm * cosSigma * (-1.0 + 2.0 * cos2SigmaM * cos2SigmaM)))
        } while (abs(lambda - lambdaP) >= Vector.MINIMUM_RESOLUTION && ++iterLimit < 100)

        val uSq = cosSqAlpha * squareRatio
        val bigA = 1.0 + uSq / 16384.0 * (4096.0 + uSq * (-768.0 + uSq * (320.0 - 175.0 * uSq)))
        val bigB = uSq / 1024.0 * (256.0 + uSq * (-128.0 + uSq * (74.0 - 47.0 * uSq)))
        val deltaSigma = bigB * sinSigma * (
            cos2SigmaM + bigB / 4.0 * (
                cosSigma * (-1.0 + 2.0 * cos2SigmaM * cos2SigmaM) -
                    bigB / 6.0 * cos2SigmaM * (-3.0 + 4.0 * sinSigma * sinSigma) *
                    (-3.0 + 4.0 * cos2SigmaM * cos2SigmaM)
                )
            )

        return zScaling * inverseScale * bigA * (sigma - deltaSigma)
    }

    /**
     * Compute a new surface [GeoPoint] starting from [from] along [bearing] for adjusted angular
     * distance [dist] using Vincenty's direct formulae.
     */
    public fun surfacePointOnBearing(from: GeoPoint, dist: Double, bearing: Double): GeoPoint {
        val lat = from.getLatitude()
        val lon = from.getLongitude()
        val sinAlpha1 = sin(bearing)
        val cosAlpha1 = cos(bearing)

        val tanU1 = (1.0 - scaledFlattening) * tan(lat)
        val cosU1 = 1.0 / sqrt(1.0 + tanU1 * tanU1)
        val sinU1 = tanU1 * cosU1

        val sigma1 = atan2(tanU1, cosAlpha1)
        val sinAlpha = cosU1 * sinAlpha1
        val cosSqAlpha = 1.0 - sinAlpha * sinAlpha
        val uSq = cosSqAlpha * squareRatio
        val bigA = 1.0 + uSq / 16384.0 * (4096.0 + uSq * (-768.0 + uSq * (320.0 - 175.0 * uSq)))
        val bigB = uSq / 1024.0 * (256.0 + uSq * (-128.0 + uSq * (74.0 - 47.0 * uSq)))

        var cos2SigmaM: Double
        var sinSigma: Double
        var cosSigma: Double
        var deltaSigma: Double

        var sigma = dist / (zScaling * inverseScale * bigA)
        var sigmaPrime: Double
        var iterations = 0
        do {
            cos2SigmaM = cos(2.0 * sigma1 + sigma)
            sinSigma = sin(sigma)
            cosSigma = cos(sigma)
            deltaSigma = bigB * sinSigma * (
                cos2SigmaM + bigB / 4.0 * (
                    cosSigma * (-1.0 + 2.0 * cos2SigmaM * cos2SigmaM) -
                        bigB / 6.0 * cos2SigmaM * (-3.0 + 4.0 * sinSigma * sinSigma) *
                        (-3.0 + 4.0 * cos2SigmaM * cos2SigmaM)
                    )
                )
            sigmaPrime = sigma
            sigma = dist / (zScaling * inverseScale * bigA) + deltaSigma
        } while (abs(sigma - sigmaPrime) >= Vector.MINIMUM_RESOLUTION && ++iterations < 100)

        val xTerm = sinU1 * sinSigma - cosU1 * cosSigma * cosAlpha1
        val phi2 = atan2(
            sinU1 * cosSigma + cosU1 * sinSigma * cosAlpha1,
            (1.0 - scaledFlattening) * sqrt(sinAlpha * sinAlpha + xTerm * xTerm),
        )
        val lambda = atan2(sinSigma * sinAlpha1, cosU1 * cosSigma - sinU1 * sinSigma * cosAlpha1)
        val cTerm = scaledFlattening / 16.0 * cosSqAlpha *
            (4.0 + scaledFlattening * (4.0 - 3.0 * cosSqAlpha))
        val lTerm = lambda - (1.0 - cTerm) * scaledFlattening * sinAlpha *
            (sigma + cTerm * sinSigma * (cos2SigmaM + cTerm * cosSigma * (-1.0 + 2.0 * cos2SigmaM * cos2SigmaM)))
        val lambda2 = (lon + lTerm + 3.0 * PI) % (2.0 * PI) - PI

        return GeoPoint(this, phi2, lambda2)
    }

    override fun write(output: DataOutput) {
        SerializableObject.writeDouble(output, a)
        SerializableObject.writeDouble(output, b)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is PlanetModel) return false
        return a == other.a && b == other.b
    }

    override fun hashCode(): Int = a.hashCode() + b.hashCode()

    override fun toString(): String = when (this) {
        SPHERE -> "PlanetModel.SPHERE"
        WGS84 -> "PlanetModel.WGS84"
        CLARKE_1866 -> "PlanetModel.CLARKE_1866"
        else -> "PlanetModel(xyScaling=$a zScaling=$b)"
    }

    /**
     * Utility class for encoding and decoding 3D coordinates into sortable 63-bit packed doc values.
     */
    public class DocValueEncoder internal constructor(
        private val planetModel: PlanetModel,
    ) {
        private val inverseXFactor: Double =
            (planetModel.getMaximumXValue() - planetModel.getMinimumXValue()) * INVERSE_MAXIMUM_VALUE
        private val inverseYFactor: Double =
            (planetModel.getMaximumYValue() - planetModel.getMinimumYValue()) * INVERSE_MAXIMUM_VALUE
        private val inverseZFactor: Double =
            (planetModel.getMaximumZValue() - planetModel.getMinimumZValue()) * INVERSE_MAXIMUM_VALUE

        private val xFactor: Double = 1.0 / inverseXFactor
        private val yFactor: Double = 1.0 / inverseYFactor
        private val zFactor: Double = 1.0 / inverseZFactor

        private val xStep: Double = inverseXFactor * STEP_FUDGE
        private val yStep: Double = inverseYFactor * STEP_FUDGE
        private val zStep: Double = inverseZFactor * STEP_FUDGE

        /** Encode [point] into a packed 64-bit doc value. */
        public fun encodePoint(point: GeoPoint): Long = encodePoint(point.x, point.y, point.z)

        /** Encode `(x, y, z)` into a packed 64-bit doc value. */
        public fun encodePoint(x: Double, y: Double, z: Double): Long {
            val xEncoded = encodeX(x)
            val yEncoded = encodeY(y)
            val zEncoded = encodeZ(z)
            return ((xEncoded and 0x1FFFFF).toLong() shl 42) or
                ((yEncoded and 0x1FFFFF).toLong() shl 21) or
                (zEncoded and 0x1FFFFF).toLong()
        }

        /** Decode a packed 64-bit [docValue] back into a [GeoPoint]. */
        public fun decodePoint(docValue: Long): GeoPoint = GeoPoint(
            decodeX((docValue shr 42).toInt() and 0x1FFFFF),
            decodeY((docValue shr 21).toInt() and 0x1FFFFF),
            decodeZ(docValue.toInt() and 0x1FFFFF),
        )

        /** Decode the X coordinate from [docValue]. */
        public fun decodeXValue(docValue: Long): Double =
            decodeX((docValue shr 42).toInt() and 0x1FFFFF)

        /** Decode the Y coordinate from [docValue]. */
        public fun decodeYValue(docValue: Long): Double =
            decodeY((docValue shr 21).toInt() and 0x1FFFFF)

        /** Decode the Z coordinate from [docValue]. */
        public fun decodeZValue(docValue: Long): Double =
            decodeZ(docValue.toInt() and 0x1FFFFF)

        /** Adjust [startValue] downward by the quantization step fudge factor for X. */
        public fun roundDownX(startValue: Double): Double = startValue - xStep

        /** Adjust [startValue] upward by the quantization step fudge factor for X. */
        public fun roundUpX(startValue: Double): Double = startValue + xStep

        /** Adjust [startValue] downward by the quantization step fudge factor for Y. */
        public fun roundDownY(startValue: Double): Double = startValue - yStep

        /** Adjust [startValue] upward by the quantization step fudge factor for Y. */
        public fun roundUpY(startValue: Double): Double = startValue + yStep

        /** Adjust [startValue] downward by the quantization step fudge factor for Z. */
        public fun roundDownZ(startValue: Double): Double = startValue - zStep

        /** Adjust [startValue] upward by the quantization step fudge factor for Z. */
        public fun roundUpZ(startValue: Double): Double = startValue + zStep

        private fun encodeX(x: Double): Int {
            if (x > planetModel.getMaximumXValue()) {
                throw IllegalArgumentException("x value exceeds planet model maximum")
            } else if (x < planetModel.getMinimumXValue()) {
                throw IllegalArgumentException("x value less than planet model minimum")
            }
            return floor((x - planetModel.getMinimumXValue()) * xFactor + 0.5).toInt()
        }

        private fun decodeX(x: Int): Double = x * inverseXFactor + planetModel.getMinimumXValue()

        private fun encodeY(y: Double): Int {
            if (y > planetModel.getMaximumYValue()) {
                throw IllegalArgumentException("y value exceeds planet model maximum")
            } else if (y < planetModel.getMinimumYValue()) {
                throw IllegalArgumentException("y value less than planet model minimum")
            }
            return floor((y - planetModel.getMinimumYValue()) * yFactor + 0.5).toInt()
        }

        private fun decodeY(y: Int): Double = y * inverseYFactor + planetModel.getMinimumYValue()

        private fun encodeZ(z: Double): Int {
            if (z > planetModel.getMaximumZValue()) {
                throw IllegalArgumentException("z value exceeds planet model maximum")
            } else if (z < planetModel.getMinimumZValue()) {
                throw IllegalArgumentException("z value less than planet model minimum")
            }
            return floor((z - planetModel.getMinimumZValue()) * zFactor + 0.5).toInt()
        }

        private fun decodeZ(z: Int): Double = z * inverseZFactor + planetModel.getMinimumZValue()

        private companion object {
            private const val INVERSE_MAXIMUM_VALUE: Double = 1.0 / 0x1FFFFF.toDouble()
            private const val STEP_FUDGE: Double = 10.0
        }
    }

    public companion object {
        private const val BITS: Int = 32

        /** Unit sphere planet model. */
        @JvmField
        public val SPHERE: PlanetModel = PlanetModel(1.0, 1.0)

        /** WGS84 ellipsoidal planet model. */
        @JvmField
        public val WGS84: PlanetModel = PlanetModel(6378137.0, 6356752.314245)

        /** Clarke 1866 ellipsoidal planet model. */
        @JvmField
        public val CLARKE_1866: PlanetModel = PlanetModel(6378206.4, 6356583.8)

        private fun getNextSafeDouble(x: Double): Double {
            var bits = x.toBits()
            bits += Int.MAX_VALUE.toLong()
            bits = bits and Int.MAX_VALUE.toLong().inv()
            return Double.fromBits(bits)
        }
    }
}
