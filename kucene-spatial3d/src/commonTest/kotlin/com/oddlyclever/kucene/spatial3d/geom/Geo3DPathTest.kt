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
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class Geo3DPathTest {
    @Test
    fun singlePointAndInvalidArguments() {
        for (pm in listOf(PlanetModel.SPHERE, PlanetModel.WGS84)) {
            val center = GeoPoint(pm, 0.1, 0.2)
            val std = GeoPathFactory.makeGeoPath(pm, 0.15, arrayOf(center, center))
            assertTrue(std is GeoStandardPath)
            assertTrue(std.isWithin(center))
            assertEquals(0.0, std.computeDistance(DistanceStyle.ARC, center), 1e-12)
            assertEquals(0.0, std.computePathCenterDistance(DistanceStyle.ARC, center), 1e-12)
            assertEquals(0.0, std.computeNearestDistance(DistanceStyle.ARC, center), 1e-12)

            val far = GeoPoint(pm, -0.9, -2.0)
            assertFalse(std.isWithin(far))
            assertEquals(Double.POSITIVE_INFINITY, std.computeDistance(DistanceStyle.ARC, far))
            assertTrue(std.computeOutsideDistance(DistanceStyle.ARC, far) > 0.5)

            val degen = GeoPathFactory.makeGeoPath(pm, 0.0, arrayOf(center))
            assertTrue(degen is GeoDegeneratePath)
            assertTrue(degen.isWithin(center))
            assertFalse(degen.isWithin(GeoPoint(pm, 0.15, 0.2)))
            assertEquals(0.0, degen.computeDistance(DistanceStyle.ARC, center), 1e-12)

            assertFailsWith<IllegalArgumentException> {
                GeoPathFactory.makeGeoPath(pm, 0.1, emptyArray())
            }
            assertFailsWith<IllegalArgumentException> {
                GeoStandardPath(pm, PI * 0.6)
            }
            val piecewise = GeoStandardPath(pm, 0.1)
            piecewise.addPoint(0.0, 0.0)
            piecewise.addPoint(0.2, 0.2)
            piecewise.done()
            assertFailsWith<IllegalStateException> {
                piecewise.addPoint(0.3, 0.3)
            }
            assertFailsWith<IllegalStateException> {
                piecewise.done()
            }
        }
    }

    @Test
    fun multiSegmentStandardAndDegeneratePaths() {
        for (pm in listOf(PlanetModel.SPHERE, PlanetModel.WGS84)) {
            val pts = arrayOf(
                GeoPoint(pm, 0.0, 0.0),
                GeoPoint(pm, 0.0, 0.3),
                GeoPoint(pm, 0.3, 0.3),
                GeoPoint(pm, 0.3, 0.6),
                GeoPoint(pm, 0.1, 0.8),
            )
            val path = GeoPathFactory.makeGeoPath(pm, 0.08, pts)
            for (pt in pts) {
                assertTrue(path.isWithin(pt))
                assertTrue(path.computePathCenterDistance(DistanceStyle.ARC, pt) < 1e-10)
            }
            val midSegment1 = GeoPoint(pm, 0.0, 0.15)
            assertTrue(path.isWithin(midSegment1))
            assertTrue(abs(path.computeNearestDistance(DistanceStyle.ARC, midSegment1) - 0.15) < 0.02)

            val bounds = XYZBounds()
            path.getBounds(bounds)
            val solid = XYZSolidFactory.makeXYZSolid(pm, bounds)
            assertTrue(solid.isWithin(GeoPoint(pm, 0.15, 0.3)))

            val overlappingCircle = GeoCircleFactory.makeGeoCircle(pm, 0.15, 0.3, 0.2)
            assertTrue(path.intersects(overlappingCircle))
            val disjointCircle = GeoCircleFactory.makeGeoCircle(pm, -0.9, -2.2, 0.1)
            assertFalse(path.intersects(disjointCircle))
            assertEquals(GeoArea.DISJOINT, disjointCircle.getRelationship(path))

            val degen = GeoPathFactory.makeGeoPath(pm, 0.0, pts)
            for (pt in pts) {
                assertTrue(degen.isWithin(pt))
            }
            assertTrue(degen.isWithin(midSegment1))
            assertEquals(0.0, degen.computeDistance(DistanceStyle.ARC, pts[0]), 1e-12)
            assertTrue(degen.computeDistance(DistanceStyle.ARC, pts.last()) > 0.8)

            val equalCopy = GeoPathFactory.makeGeoPath(pm, 0.08, pts.toList())
            assertEquals(path, equalCopy)
            assertEquals(path.hashCode(), equalCopy.hashCode())
            assertNotEquals<GeoPath>(path, degen)
        }
    }
}
