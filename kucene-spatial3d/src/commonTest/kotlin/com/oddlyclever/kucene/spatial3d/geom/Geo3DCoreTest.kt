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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Geo3DCoreTest {
    @Test
    fun planetModelPropertiesAndEncoding() {
        assertTrue(PlanetModel.SPHERE.isSphere())
        assertFalse(PlanetModel.WGS84.isSphere())
        assertFalse(PlanetModel.CLARKE_1866.isSphere())
        assertEquals("PlanetModel.SPHERE", PlanetModel.SPHERE.toString())
        assertEquals("PlanetModel.WGS84", PlanetModel.WGS84.toString())
        assertEquals("PlanetModel.CLARKE_1866", PlanetModel.CLARKE_1866.toString())

        for (pm in listOf(PlanetModel.SPHERE, PlanetModel.WGS84, PlanetModel.CLARKE_1866)) {
            assertTrue(pm.pointOnSurface(pm.NORTH_POLE))
            assertTrue(pm.pointOnSurface(pm.SOUTH_POLE))
            assertTrue(pm.pointOnSurface(pm.MIN_X_POLE))
            assertTrue(pm.pointOnSurface(pm.MAX_X_POLE))
            assertTrue(pm.pointOnSurface(pm.MIN_Y_POLE))
            assertTrue(pm.pointOnSurface(pm.MAX_Y_POLE))

            val pt = GeoPoint(pm, 0.45, -1.2)
            assertTrue(pm.pointOnSurface(pt))
            val enc = pm.docValueEncoder.encodePoint(pt)
            val dec = pm.docValueEncoder.decodePoint(enc)
            assertEquals(pt.x, dec.x, 1e-5)
            assertEquals(pt.y, dec.y, 1e-5)
            assertEquals(pt.z, dec.z, 1e-5)

            val encMax = pm.encodeValue(pm.MAX_VALUE)
            assertTrue(abs(pm.decodeValue(encMax) - pm.MAX_VALUE) < 1e-7)
        }
    }

    @Test
    fun surfaceDistanceAndBearingRoundTrip() {
        val pm = PlanetModel.WGS84
        val start = GeoPoint(pm, 0.7, -1.1)
        val bearing = 0.85
        val dist = 0.25
        val dest = pm.surfacePointOnBearing(start, dist, bearing)
        assertTrue(pm.pointOnSurface(dest))
        val computed = pm.surfaceDistance(start, dest)
        assertEquals(dist, computed, 1e-9)

        val mid = pm.bisection(start, dest)
        assertNotNull(mid)
        assertTrue(pm.pointOnSurface(mid))
    }

    @Test
    fun vectorGramSchmidtAndGeoPointAngles() {
        val a = Vector(1.0, 0.0, 0.0)
        val b = Vector(1.0, 1.0e-9, 0.0)
        val perp = Vector(a, b)
        assertEquals(0.0, perp.dotProduct(a), Vector.MINIMUM_RESOLUTION)
        assertEquals(0.0, perp.dotProduct(b), Vector.MINIMUM_RESOLUTION)
        assertEquals(1.0, perp.magnitude(), Vector.MINIMUM_RESOLUTION)

        assertFailsWith<IllegalArgumentException> {
            Vector(a, a)
        }

        val gp = GeoPoint(PlanetModel.WGS84, 0.3, -2.1)
        assertEquals(0.3, gp.getLatitude(), 1e-12)
        assertEquals(-2.1, gp.getLongitude(), 1e-12)
    }

    @Test
    fun planeIntersectionsInterpolationAndBounds() {
        val pm = PlanetModel.WGS84
        val p1 = GeoPoint(pm, 0.1, 0.2)
        val p2 = GeoPoint(pm, 0.6, 0.9)
        val p3 = GeoPoint(pm, 0.4, -0.3)

        val plane = Plane(p1, p2)
        assertTrue(plane.evaluateIsZero(p1))
        assertTrue(plane.evaluateIsZero(p2))
        assertNull(plane.findIntersections(pm, plane))

        val sided = SidedPlane(p3, p1, p2)
        assertTrue(sided.isWithin(p3))
        assertTrue(sided.isWithin(p1))
        val flipped = SidedPlane(sided)
        assertFalse(flipped.isWithin(p3))

        val midPoints = plane.interpolate(pm, p1, p2, doubleArrayOf(0.5))
        assertEquals(1, midPoints.size)
        assertTrue(pm.pointOnSurface(midPoints[0]))
        assertTrue(plane.evaluateIsZero(midPoints[0]))

        val perp = Plane.constructPerpendicularCenterPlaneTwoPoints(p1, p2)
        val hits = plane.findIntersections(pm, perp)
        assertNotNull(hits)
        assertTrue(hits.isNotEmpty())

        val arcPts = plane.findArcDistancePoints(pm, 0.2, p1, sided)
        assertTrue(arcPts.isNotEmpty())

        val xyzBounds = XYZBounds()
        xyzBounds.addPlane(pm, plane, sided)
        assertTrue(xyzBounds.isWithin(p1))
        assertTrue(xyzBounds.isWithin(p2))

        val latLonBounds = LatLonBounds()
        latLonBounds.addPlane(pm, plane, sided)
        assertNotNull(latLonBounds.getMinLatitude())
        assertNotNull(latLonBounds.getMaxLatitude())
    }

    @Test
    fun distanceStylesBehaveConsistently() {
        val pm = PlanetModel.SPHERE
        val a = GeoPoint(pm, 0.0, 0.0)
        val b = GeoPoint(pm, 0.0, PI / 3.0)
        assertEquals(PI / 3.0, DistanceStyle.ARC.computeDistance(a, b), 1e-12)
        assertEquals(1.0, DistanceStyle.LINEAR.computeDistance(a, b), 1e-12)
        assertEquals(1.0, DistanceStyle.LINEAR_SQUARED.computeDistance(a, b), 1e-12)
        assertTrue(DistanceStyle.NORMAL.computeDistance(a, b) > 0.0)
        val agg = DistanceStyle.LINEAR_SQUARED.aggregateDistances(
            DistanceStyle.LINEAR_SQUARED.toAggregationForm(4.0),
            DistanceStyle.LINEAR_SQUARED.toAggregationForm(9.0),
        )
        assertEquals(25.0, DistanceStyle.LINEAR_SQUARED.fromAggregationForm(agg), 1e-12)
    }
}
