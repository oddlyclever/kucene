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

import kotlin.math.PI
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.apache.lucene.spatial3d.geom.Bounds as JBounds
import org.apache.lucene.spatial3d.geom.DistanceStyle as JDistanceStyle
import org.apache.lucene.spatial3d.geom.GeoPoint as JGeoPoint
import org.apache.lucene.spatial3d.geom.LatLonBounds as JLatLonBounds
import org.apache.lucene.spatial3d.geom.Plane as JPlane
import org.apache.lucene.spatial3d.geom.PlanetModel as JPlanetModel
import org.apache.lucene.spatial3d.geom.SidedPlane as JSidedPlane
import org.apache.lucene.spatial3d.geom.Vector as JVector
import org.apache.lucene.spatial3d.geom.XYZBounds as JXYZBounds

class LuceneGeo3DCoreParityTest {
    private val models = listOf(
        PlanetModel.SPHERE to JPlanetModel.SPHERE,
        PlanetModel.WGS84 to JPlanetModel.WGS84,
        PlanetModel.CLARKE_1866 to JPlanetModel.CLARKE_1866,
        PlanetModel(1.0, 0.9) to JPlanetModel(1.0, 0.9),
    )

    @Test
    fun planetModelConstantsAndEncodingMatchLucene() {
        for ((k, j) in models) {
            assertEquals(j.a, k.a, 0.0)
            assertEquals(j.b, k.b, 0.0)
            assertEquals(j.meanRadius, k.meanRadius, 1e-15)
            assertEquals(j.xyScaling, k.xyScaling, 1e-15)
            assertEquals(j.zScaling, k.zScaling, 1e-15)
            assertEquals(j.minimumPoleDistance, k.minimumPoleDistance, 1e-15)
            assertEquals(j.MAX_VALUE, k.MAX_VALUE, 0.0)
            assertEquals(j.DECODE, k.DECODE, 0.0)
            assertEquals(j.MIN_ENCODED_VALUE, k.MIN_ENCODED_VALUE)
            assertEquals(j.MAX_ENCODED_VALUE, k.MAX_ENCODED_VALUE)
            assertEquals(j.toString(), k.toString())

            val step = k.MAX_VALUE * 0.1
            var v = -k.MAX_VALUE
            while (v <= k.MAX_VALUE + 1e-12) {
                val clamped = v.coerceIn(-k.MAX_VALUE, k.MAX_VALUE)
                val kEnc = k.encodeValue(clamped)
                val jEnc = j.encodeValue(clamped)
                assertEquals(jEnc, kEnc)
                assertEquals(j.decodeValue(jEnc), k.decodeValue(kEnc), 0.0)
                v += step
            }

            val rng = Random(134)
            repeat(50) {
                val lat = rng.nextDouble(-PI * 0.49, PI * 0.49)
                val lon = rng.nextDouble(-PI * 0.99, PI * 0.99)
                val kp = GeoPoint(k, lat, lon)
                val jp = JGeoPoint(j, lat, lon)
                assertEquals(jp.x, kp.x, 1e-15)
                assertEquals(jp.y, kp.y, 1e-15)
                assertEquals(jp.z, kp.z, 1e-15)
                assertEquals(jp.latitude, kp.getLatitude(), 1e-15)
                assertEquals(jp.longitude, kp.getLongitude(), 1e-15)
                assertEquals(
                    j.docValueEncoder.encodePoint(jp),
                    k.docValueEncoder.encodePoint(kp),
                )
                assertEquals(
                    j.docValueEncoder.roundDownX(jp.x),
                    k.docValueEncoder.roundDownX(kp.x),
                    1e-15,
                )
                assertEquals(
                    j.docValueEncoder.roundUpZ(jp.z),
                    k.docValueEncoder.roundUpZ(kp.z),
                    1e-15,
                )
            }
        }
    }

    @Test
    fun surfaceDistanceAndBearingMatchLucene() {
        val rng = Random(13401)
        for ((k, j) in models) {
            repeat(40) {
                val lat1 = rng.nextDouble(-1.4, 1.4)
                val lon1 = rng.nextDouble(-3.0, 3.0)
                val lat2 = rng.nextDouble(-1.4, 1.4)
                val lon2 = rng.nextDouble(-3.0, 3.0)
                val kp1 = GeoPoint(k, lat1, lon1)
                val kp2 = GeoPoint(k, lat2, lon2)
                val jp1 = JGeoPoint(j, lat1, lon1)
                val jp2 = JGeoPoint(j, lat2, lon2)

                assertEquals(j.surfaceDistance(jp1, jp2), k.surfaceDistance(kp1, kp2), 1e-14)

                val bearing = rng.nextDouble(0.0, 2.0 * PI)
                val dist = rng.nextDouble(0.01, 1.2)
                val kb = k.surfacePointOnBearing(kp1, dist, bearing)
                val jb = j.surfacePointOnBearing(jp1, dist, bearing)
                assertEquals(jb.x, kb.x, 1e-14)
                assertEquals(jb.y, kb.y, 1e-14)
                assertEquals(jb.z, kb.z, 1e-14)

                val km = k.bisection(kp1, kp2)
                val jm = j.bisection(jp1, jp2)
                if (jm == null) {
                    assertNull(km)
                } else {
                    assertNotNull(km)
                    assertEquals(jm.x, km.x, 1e-14)
                    assertEquals(jm.y, km.y, 1e-14)
                    assertEquals(jm.z, km.z, 1e-14)
                }
            }
        }
    }

    @Test
    fun planesSidedPlanesBoundsAndDistancesMatchLucene() {
        val rng = Random(13402)
        val styles = listOf(
            DistanceStyle.ARC to JDistanceStyle.ARC,
            DistanceStyle.LINEAR to JDistanceStyle.LINEAR,
            DistanceStyle.LINEAR_SQUARED to JDistanceStyle.LINEAR_SQUARED,
            DistanceStyle.NORMAL to JDistanceStyle.NORMAL,
            DistanceStyle.NORMAL_SQUARED to JDistanceStyle.NORMAL_SQUARED,
        )

        for ((km, jm) in models) {
            repeat(30) {
                val latA = rng.nextDouble(-1.0, 1.0)
                val lonA = rng.nextDouble(-2.5, 2.5)
                val latB = latA + rng.nextDouble(0.15, 0.5)
                val lonB = lonA + rng.nextDouble(0.15, 0.5)
                val latC = latA - rng.nextDouble(0.2, 0.5)
                val lonC = lonA + rng.nextDouble(-0.4, 0.4)

                val ka = GeoPoint(km, latA, lonA)
                val kb = GeoPoint(km, latB, lonB)
                val kc = GeoPoint(km, latC, lonC)
                val ja = JGeoPoint(jm, latA, lonA)
                val jb = JGeoPoint(jm, latB, lonB)
                val jc = JGeoPoint(jm, latC, lonC)

                if (Plane.arePointsCoplanar(ka, kb, kc)) return@repeat

                val kPlane = Plane(ka, kb)
                val jPlane = JPlane(ja, jb)
                assertEquals(jPlane.x, kPlane.x, 1e-14)
                assertEquals(jPlane.y, kPlane.y, 1e-14)
                assertEquals(jPlane.z, kPlane.z, 1e-14)
                assertEquals(jPlane.D, kPlane.D, 1e-14)

                val kSided = SidedPlane(kc, ka, kb)
                val jSided = JSidedPlane(jc, ja, jb)
                assertEquals(jSided.sigNum, kSided.sigNum, 0.0)
                assertEquals(jSided.isWithin(ja), kSided.isWithin(ka))
                assertEquals(jSided.isWithin(jc), kSided.isWithin(kc))

                val kPerp = Plane.constructPerpendicularCenterPlaneTwoPoints(ka, kb)
                val jPerp = JPlane.constructPerpendicularCenterPlaneTwoPoints(ja, jb)
                assertEquals(jPerp.x, kPerp.x, 1e-14)
                assertEquals(jPerp.y, kPerp.y, 1e-14)
                assertEquals(jPerp.z, kPerp.z, 1e-14)
                assertEquals(jPerp.D, kPerp.D, 1e-14)

                val kIntersections = kPlane.findIntersections(km, kPerp, kSided)
                val jIntersections = jPlane.findIntersections(jm, jPerp, jSided)
                assertNotNull(kIntersections)
                assertNotNull(jIntersections)
                assertEquals(jIntersections.size, kIntersections.size)
                for (idx in jIntersections.indices) {
                    assertEquals(jIntersections[idx].x, kIntersections[idx].x, 1e-13)
                    assertEquals(jIntersections[idx].y, kIntersections[idx].y, 1e-13)
                    assertEquals(jIntersections[idx].z, kIntersections[idx].z, 1e-13)
                }

                val kInterp = kPlane.interpolate(km, ka, kb, doubleArrayOf(0.25, 0.5, 0.75))
                val jInterp = jPlane.interpolate(jm, ja, jb, doubleArrayOf(0.25, 0.5, 0.75))
                assertEquals(jInterp.size, kInterp.size)
                for (idx in jInterp.indices) {
                    assertEquals(jInterp[idx].x, kInterp[idx].x, 1e-14)
                    assertEquals(jInterp[idx].y, kInterp[idx].y, 1e-14)
                    assertEquals(jInterp[idx].z, kInterp[idx].z, 1e-14)
                }

                for ((ks, js) in styles) {
                    assertEquals(
                        js.computeDistance(ja, jc),
                        ks.computeDistance(ka, kc),
                        1e-14,
                    )
                    assertEquals(
                        js.computeDistance(jm, jPlane, jc, jSided),
                        ks.computeDistance(km, kPlane, kc, kSided),
                        1e-12,
                    )
                }

                val kXyz = XYZBounds()
                val jXyz = JXYZBounds()
                kXyz.addPlane(km, kPlane, kSided)
                jXyz.addPlane(jm, jPlane, jSided)
                assertEquals(jXyz.minimumX, kXyz.getMinimumX())
                assertEquals(jXyz.maximumX, kXyz.getMaximumX())
                assertEquals(jXyz.minimumY, kXyz.getMinimumY())
                assertEquals(jXyz.maximumY, kXyz.getMaximumY())
                assertEquals(jXyz.minimumZ, kXyz.getMinimumZ())
                assertEquals(jXyz.maximumZ, kXyz.getMaximumZ())

                val kLatLon = LatLonBounds()
                val jLatLon = JLatLonBounds()
                kLatLon.addPlane(km, kPlane, kSided)
                jLatLon.addPlane(jm, jPlane, jSided)
                assertEquals(jLatLon.checkNoLongitudeBound(), kLatLon.checkNoLongitudeBound())
                assertEquals(jLatLon.minLatitude, kLatLon.getMinLatitude())
                assertEquals(jLatLon.maxLatitude, kLatLon.getMaxLatitude())
                assertEquals(jLatLon.leftLongitude, kLatLon.getLeftLongitude())
                assertEquals(jLatLon.rightLongitude, kLatLon.getRightLongitude())
                assertTrue(kXyz.isWithin(ka))
            }
        }
    }
}
