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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Geo3DPolygonTest {
    @Test
    fun convexConcaveTiledHoledAndDatelinePolygons() {
        for (pm in listOf(PlanetModel.SPHERE, PlanetModel.WGS84)) {
            // Degenerate returns null
            assertNull(GeoPolygonFactory.makeGeoPolygon(pm, listOf(GeoPoint(pm, 0.0, 0.0), GeoPoint(pm, 0.1, 0.1))))

            // Convex quad
            val quad =
                listOf(
                    GeoPoint(pm, -0.2, -0.2),
                    GeoPoint(pm, -0.2, 0.2),
                    GeoPoint(pm, 0.2, 0.2),
                    GeoPoint(pm, 0.2, -0.2),
                )
            val convexPoly = assertNotNull(GeoPolygonFactory.makeGeoPolygon(pm, quad))
            assertTrue(convexPoly.isWithin(GeoPoint(pm, 0.0, 0.0)))
            assertFalse(convexPoly.isWithin(GeoPoint(pm, 0.5, 0.5)))

            // Explicit convex vs concave complement
            val directConvex = GeoPolygonFactory.makeGeoConvexPolygon(pm, quad)
            assertTrue(directConvex.isWithin(GeoPoint(pm, 0.0, 0.0)))
            assertFalse(directConvex.isWithin(GeoPoint(pm, -0.8, 1.5)))

            val directConcave = GeoPolygonFactory.makeGeoConcavePolygon(pm, quad)
            assertFalse(directConcave.isWithin(GeoPoint(pm, 0.0, 0.0)))
            assertTrue(directConcave.isWithin(GeoPoint(pm, -0.8, 1.5)))

            // Non-convex L-shaped polygon requiring tiling
            val lShape =
                listOf(
                    GeoPoint(pm, 0.0, 0.0),
                    GeoPoint(pm, 0.0, 0.4),
                    GeoPoint(pm, 0.15, 0.4),
                    GeoPoint(pm, 0.15, 0.15),
                    GeoPoint(pm, 0.4, 0.15),
                    GeoPoint(pm, 0.4, 0.0),
                )
            val lPoly = assertNotNull(GeoPolygonFactory.makeGeoPolygon(pm, lShape))
            assertTrue(lPoly.isWithin(GeoPoint(pm, 0.05, 0.05)))
            assertTrue(lPoly.isWithin(GeoPoint(pm, 0.3, 0.05)))
            assertFalse(lPoly.isWithin(GeoPoint(pm, 0.3, 0.3)))

            // Polygon with hole via PolygonDescription
            val outer =
                listOf(
                    GeoPoint(pm, -0.3, -0.3),
                    GeoPoint(pm, -0.3, 0.3),
                    GeoPoint(pm, 0.3, 0.3),
                    GeoPoint(pm, 0.3, -0.3),
                )
            val innerHole =
                listOf(
                    GeoPoint(pm, -0.1, -0.1),
                    GeoPoint(pm, 0.1, -0.1),
                    GeoPoint(pm, 0.1, 0.1),
                    GeoPoint(pm, -0.1, 0.1),
                )
            val holed =
                assertNotNull(
                    GeoPolygonFactory.makeGeoPolygon(
                        pm,
                        GeoPolygonFactory.PolygonDescription(
                            outer,
                            listOf(GeoPolygonFactory.PolygonDescription(innerHole)),
                        ),
                    ),
                )
            assertFalse(holed.isWithin(GeoPoint(pm, 0.0, 0.0)))
            assertTrue(holed.isWithin(GeoPoint(pm, 0.2, 0.2)))

            // Dateline crossing polygon
            val dateline =
                listOf(
                    GeoPoint(pm, -0.2, 2.9),
                    GeoPoint(pm, -0.2, -2.9),
                    GeoPoint(pm, 0.2, -2.9),
                    GeoPoint(pm, 0.2, 2.9),
                )
            val datelinePoly = assertNotNull(GeoPolygonFactory.makeGeoPolygon(pm, dateline))
            assertTrue(datelinePoly.isWithin(GeoPoint(pm, 0.0, PI)))
            assertFalse(datelinePoly.isWithin(GeoPoint(pm, 0.0, 0.0)))

            // Invalid incremental state
            val inc = GeoConvexPolygon(pm, 0.0, 0.0)
            inc.addPoint(0.0, 0.2, false)
            assertFailsWith<IllegalArgumentException> {
                inc.done(false)
            }
        }
    }

    @Test
    fun largeComplexPolygonAndPoleRing() {
        for (pm in listOf(PlanetModel.SPHERE, PlanetModel.WGS84)) {
            val n = 120
            val ring =
                List(n) { i ->
                    val angle = 2.0 * PI * i / n
                    GeoPoint(pm, 0.25 * sin(angle), 0.25 * cos(angle))
                }
            val holeRing =
                List(n) { i ->
                    val angle = -2.0 * PI * i / n
                    GeoPoint(pm, 0.08 * sin(angle), 0.08 * cos(angle))
                }
            val complex =
                assertNotNull(
                    GeoPolygonFactory.makeGeoPolygon(
                        pm,
                        GeoPolygonFactory.PolygonDescription(
                            ring,
                            listOf(GeoPolygonFactory.PolygonDescription(holeRing)),
                        ),
                    ),
                )
            assertTrue(complex is GeoComplexPolygon)
            assertFalse(complex.isWithin(GeoPoint(pm, 0.0, 0.0)))
            assertTrue(complex.isWithin(GeoPoint(pm, 0.15, 0.0)))
            assertFalse(complex.isWithin(GeoPoint(pm, 0.5, 0.5)))
            assertTrue(complex.intersects(GeoCircleFactory.makeGeoCircle(pm, 0.15, 0.15, 0.15)))
            assertEquals(GeoArea.DISJOINT, complex.getRelationship(GeoCircleFactory.makeGeoCircle(pm, -0.8, 2.0, 0.1)))

            // North pole ring
            val poleRing =
                listOf(
                    GeoPoint(pm, 1.3, 0.0),
                    GeoPoint(pm, 1.3, 1.5),
                    GeoPoint(pm, 1.3, 3.0),
                    GeoPoint(pm, 1.3, -1.5),
                )
            val polarPoly = assertNotNull(GeoPolygonFactory.makeGeoPolygon(pm, poleRing))
            assertTrue(polarPoly.isWithin(pm.NORTH_POLE))
            assertFalse(polarPoly.isWithin(pm.SOUTH_POLE))
        }
    }
}
