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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Geo3DShapesTest {
    @Test
    fun geoBBoxFactoryVariantsAndOperations() {
        for (pm in listOf(PlanetModel.SPHERE, PlanetModel.WGS84)) {
            val world = GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, -PI * 0.5, -PI, PI)
            assertTrue(world.isWithin(GeoPoint(pm, 0.2, -1.5)))
            assertEquals(GeoArea.WITHIN, world.getRelationship(GeoCircleFactory.makeGeoCircle(pm, 0.0, 0.0, 0.2)))

            val boxes = listOf(
                GeoBBoxFactory.makeGeoBBox(pm, 0.5, -0.3, -0.4, 0.6),
                GeoBBoxFactory.makeGeoBBox(pm, 0.4, -0.2, -2.0, 2.2),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, 0.4, -0.5, 0.5),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, 0.4, -2.5, 2.5),
                GeoBBoxFactory.makeGeoBBox(pm, -0.4, -PI * 0.5, -0.5, 0.5),
                GeoBBoxFactory.makeGeoBBox(pm, -0.4, -PI * 0.5, -2.5, 2.5),
                GeoBBoxFactory.makeGeoBBox(pm, 0.5, -0.5, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, 0.3, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(pm, -0.3, -PI * 0.5, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, -PI * 0.5, 0.2, 0.8),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, -PI * 0.5, -2.0, 2.0),
                GeoBBoxFactory.makeGeoBBox(pm, 0.3, 0.3, 0.2, 0.8),
                GeoBBoxFactory.makeGeoBBox(pm, 0.3, 0.3, -2.0, 2.0),
                GeoBBoxFactory.makeGeoBBox(pm, 0.5, -0.2, 0.4, 0.4),
                GeoBBoxFactory.makeGeoBBox(pm, 0.3, 0.3, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, -PI * 0.5, 0.4, 0.4),
                GeoBBoxFactory.makeGeoBBox(pm, 0.3, 0.3, 0.4, 0.4),
            )
            for (box in boxes) {
                if (pm.isSphere() || box !is GeoDegenerateLatitudeZone) {
                    assertTrue(box.isWithin(box.getCenter()))
                    assertEquals(0.0, box.computeOutsideDistance(DistanceStyle.ARC, box.getCenter()), 1e-12)
                }
                val expanded = box.expand(0.1)
                assertTrue(expanded.isWithin(box.getCenter()))
                val xyz = XYZBounds()
                box.getBounds(xyz)
                val solid = XYZSolidFactory.makeXYZSolid(pm, xyz)
                assertTrue(solid.isWithin(box.getCenter()))
            }
        }
    }

    @Test
    fun circlesPointShapeAndS2Quad() {
        val pm = PlanetModel.WGS84
        val c1 = GeoCircleFactory.makeGeoCircle(pm, 0.4, -0.8, 0.25)
        assertTrue(c1.isWithin(GeoPoint(pm, 0.4, -0.8)))
        assertFalse(c1.isWithin(GeoPoint(pm, -0.8, 1.5)))
        assertEquals(0.0, c1.computeDistance(DistanceStyle.ARC, c1.getCenter()), 1e-12)

        val exact = GeoCircleFactory.makeExactGeoCircle(pm, 0.3, 0.5, 0.1, 1e-5)
        assertTrue(exact.isWithin(exact.getCenter()))
        assertFalse(exact.isWithin(GeoPoint(pm, -0.5, -1.5)))

        val pt = GeoPointShapeFactory.makeGeoPointShape(pm, 0.1, 0.2)
        assertTrue(pt.isWithin(GeoPoint(pm, 0.1, 0.2)))
        assertEquals(0.0, pt.getRadius(), 0.0)

        val p1 = GeoPoint(pm, -0.1, -0.1)
        val p2 = GeoPoint(pm, -0.1, 0.1)
        val p3 = GeoPoint(pm, 0.1, 0.1)
        val p4 = GeoPoint(pm, 0.1, -0.1)
        val s2 = GeoS2ShapeFactory.makeGeoS2Shape(pm, p1, p2, p3, p4)
        assertTrue(s2.isWithin(GeoPoint(pm, 0.0, 0.0)))
        assertFalse(s2.isWithin(GeoPoint(pm, 0.5, 0.5)))
    }

    @Test
    fun xyzSolidsAndComposites() {
        val pm = PlanetModel.SPHERE
        val box = GeoBBoxFactory.makeGeoBBox(pm, 0.4, 0.1, 0.2, 0.6)
        val xyz = XYZBounds()
        box.getBounds(xyz)
        val solid = XYZSolidFactory.makeXYZSolid(pm, xyz)
        assertTrue(
            solid.getRelationship(box) == GeoArea.WITHIN ||
                solid.getRelationship(box) == GeoArea.OVERLAPS,
        )

        val dX = XYZSolidFactory.makeXYZSolid(pm, 0.5, 0.5, -0.5, 0.5, -0.5, 0.5)
        val dY = XYZSolidFactory.makeXYZSolid(pm, -0.5, 0.5, 0.5, 0.5, -0.9, 0.9)
        val dZ = XYZSolidFactory.makeXYZSolid(pm, -0.9, 0.9, -0.5, 0.5, 0.5, 0.5)
        val lineX = XYZSolidFactory.makeXYZSolid(pm, -0.9, 0.9, 0.2, 0.2, 0.1, 0.1)
        val lineY = XYZSolidFactory.makeXYZSolid(pm, 0.2, 0.2, -0.9, 0.9, 0.1, 0.1)
        val lineZ = XYZSolidFactory.makeXYZSolid(pm, 0.2, 0.2, 0.1, 0.1, -0.9, 0.9)
        val pt = GeoPoint(pm, 0.2, 0.3)
        val dPt = XYZSolidFactory.makeXYZSolid(pm, pt.x, pt.x, pt.y, pt.y, pt.z, pt.z)
        assertTrue(dPt.isWithin(pt))
        assertEquals(GeoArea.DISJOINT, dX.getRelationship(GeoBBoxFactory.makeGeoBBox(pm, 0.1, -0.1, 2.0, 2.5)))
        assertTrue(dY.isWithin(GeoPoint(0.0, 0.5, kotlin.math.sqrt(0.75))))
        assertTrue(dZ.isWithin(GeoPoint(kotlin.math.sqrt(0.75), 0.0, 0.5)))
        assertTrue(lineX.equals(lineX) && !lineY.equals(lineZ))

        val compArea = GeoCompositeAreaShape(pm)
        compArea.addShape(GeoCircleFactory.makeGeoCircle(pm, 0.2, 0.2, 0.1))
        compArea.addShape(GeoCircleFactory.makeGeoCircle(pm, -0.4, -0.5, 0.1))
        assertEquals(2, compArea.size())
        assertTrue(compArea.isWithin(GeoPoint(pm, 0.2, 0.2)))
        assertTrue(compArea.isWithin(GeoPoint(pm, -0.4, -0.5)))
        assertFalse(compArea.isWithin(GeoPoint(pm, 0.8, 1.5)))

        val compMem = GeoCompositeMembershipShape(pm)
        compMem.addShape(GeoCircleFactory.makeGeoCircle(pm, 0.2, 0.2, 0.1))
        assertEquals(0.0, compMem.computeOutsideDistance(DistanceStyle.ARC, GeoPoint(pm, 0.2, 0.2)), 0.0)
        assertFailsWith<IllegalArgumentException> {
            compMem.addShape(GeoCircleFactory.makeGeoCircle(PlanetModel.WGS84, 0.2, 0.2, 0.1))
        }
    }
}
