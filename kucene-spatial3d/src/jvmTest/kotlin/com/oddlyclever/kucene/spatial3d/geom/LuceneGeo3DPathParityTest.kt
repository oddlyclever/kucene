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

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import org.apache.lucene.spatial3d.geom.DistanceStyle as JDistanceStyle
import org.apache.lucene.spatial3d.geom.GeoBBoxFactory as JGeoBBoxFactory
import org.apache.lucene.spatial3d.geom.GeoCircleFactory as JGeoCircleFactory
import org.apache.lucene.spatial3d.geom.GeoPath as JGeoPath
import org.apache.lucene.spatial3d.geom.GeoPathFactory as JGeoPathFactory
import org.apache.lucene.spatial3d.geom.GeoPoint as JGeoPoint
import org.apache.lucene.spatial3d.geom.LatLonBounds as JLatLonBounds
import org.apache.lucene.spatial3d.geom.PlanetModel as JPlanetModel
import org.apache.lucene.spatial3d.geom.XYZBounds as JXYZBounds

class LuceneGeo3DPathParityTest {
    private val models = listOf(
        PlanetModel.SPHERE to JPlanetModel.SPHERE,
        PlanetModel.WGS84 to JPlanetModel.WGS84,
    )

    private val distanceStyles = listOf(
        DistanceStyle.ARC to JDistanceStyle.ARC,
        DistanceStyle.LINEAR to JDistanceStyle.LINEAR,
        DistanceStyle.LINEAR_SQUARED to JDistanceStyle.LINEAR_SQUARED,
        DistanceStyle.NORMAL to JDistanceStyle.NORMAL,
        DistanceStyle.NORMAL_SQUARED to JDistanceStyle.NORMAL_SQUARED,
    )

    private fun assertDoubleParity(expected: Double, actual: Double, tol: Double = 1e-11) {
        if (expected.isInfinite() && actual.isInfinite()) {
            assertEquals(expected > 0, actual > 0)
            return
        }
        assertEquals(expected, actual, tol)
    }

    @Test
    fun geoPathsMatchLucene106() {
        val rawPaths = listOf(
            // Single point
            0.15 to listOf(0.1 to 0.2),
            // Two points + duplicate collapse
            0.08 to listOf(0.0 to 0.0, 0.0 to 0.0, 0.25 to 0.35),
            // Right-angle bent path
            0.07 to listOf(0.0 to -0.2, 0.0 to 0.2, 0.3 to 0.2),
            // Six-vertex zig-zag exercising TreeBuilder balancing and dual-circle joints
            0.05 to listOf(
                -0.2 to -0.4,
                -0.1 to -0.1,
                0.15 to -0.05,
                0.2 to 0.25,
                0.05 to 0.5,
                -0.25 to 0.6,
            ),
            // Degenerate single point
            0.0 to listOf(-0.3 to 0.4),
            // Degenerate multi-point path
            0.0 to listOf(0.0 to -0.3, 0.0 to 0.1, 0.25 to 0.35),
        )

        val rng = Random(13601)
        val probeCoords = buildList {
            for ((_, coords) in rawPaths) {
                for ((lat, lon) in coords) {
                    add(lat to lon)
                    add((lat + 0.03) to (lon - 0.02))
                }
            }
            add(0.0 to 0.1)
            add(0.15 to 0.2)
            repeat(30) {
                add(rng.nextDouble(-1.2, 1.2) to rng.nextDouble(-2.8, 2.8))
            }
        }

        for ((km, jm) in models) {
            val kProbeShapes = listOf(
                GeoCircleFactory.makeGeoCircle(km, 0.05, 0.15, 0.25),
                GeoBBoxFactory.makeGeoBBox(km, 0.3, -0.3, -0.2, 0.4),
            )
            val jProbeShapes = listOf(
                JGeoCircleFactory.makeGeoCircle(jm, 0.05, 0.15, 0.25),
                JGeoBBoxFactory.makeGeoBBox(jm, 0.3, -0.3, -0.2, 0.4),
            )

            for ((cutoff, coords) in rawPaths) {
                val kPts = coords.map { (lat, lon) -> GeoPoint(km, lat, lon) }.toTypedArray()
                val jPts = coords.map { (lat, lon) -> JGeoPoint(jm, lat, lon) }.toTypedArray()
                val kPath: GeoPath = GeoPathFactory.makeGeoPath(km, cutoff, kPts)
                val jPath: JGeoPath = JGeoPathFactory.makeGeoPath(jm, cutoff, jPts)

                val kXyz = XYZBounds().also { kPath.getBounds(it) }
                val jXyz = JXYZBounds().also { jPath.getBounds(it) }
                assertEquals(jXyz.getMinimumX()!!, kXyz.getMinimumX()!!, 1e-11)
                assertEquals(jXyz.getMaximumX()!!, kXyz.getMaximumX()!!, 1e-11)
                assertEquals(jXyz.getMinimumY()!!, kXyz.getMinimumY()!!, 1e-11)
                assertEquals(jXyz.getMaximumY()!!, kXyz.getMaximumY()!!, 1e-11)
                assertEquals(jXyz.getMinimumZ()!!, kXyz.getMinimumZ()!!, 1e-11)
                assertEquals(jXyz.getMaximumZ()!!, kXyz.getMaximumZ()!!, 1e-11)

                val kLatLon = LatLonBounds().also { kPath.getBounds(it) }
                val jLatLon = JLatLonBounds().also { jPath.getBounds(it) }
                assertEquals(jLatLon.checkNoTopLatitudeBound(), kLatLon.checkNoTopLatitudeBound())
                assertEquals(jLatLon.checkNoBottomLatitudeBound(), kLatLon.checkNoBottomLatitudeBound())
                assertEquals(jLatLon.checkNoLongitudeBound(), kLatLon.checkNoLongitudeBound())
                if (!jLatLon.checkNoTopLatitudeBound()) {
                    assertEquals(jLatLon.getMaxLatitude()!!, kLatLon.getMaxLatitude()!!, 1e-11)
                }
                if (!jLatLon.checkNoBottomLatitudeBound()) {
                    assertEquals(jLatLon.getMinLatitude()!!, kLatLon.getMinLatitude()!!, 1e-11)
                }

                for (i in kProbeShapes.indices) {
                    assertEquals(jPath.intersects(jProbeShapes[i]), kPath.intersects(kProbeShapes[i]))
                    assertEquals(jProbeShapes[i].getRelationship(jPath), kProbeShapes[i].getRelationship(kPath))
                }

                for ((lat, lon) in probeCoords) {
                    val kp = GeoPoint(km, lat, lon)
                    val jp = JGeoPoint(jm, lat, lon)
                    assertEquals(jPath.isWithin(jp), kPath.isWithin(kp))
                    for ((ks, js) in distanceStyles) {
                        assertDoubleParity(jPath.computeDistance(js, jp), kPath.computeDistance(ks, kp))
                        assertDoubleParity(jPath.computeDeltaDistance(js, jp), kPath.computeDeltaDistance(ks, kp))
                        assertDoubleParity(jPath.computeNearestDistance(js, jp), kPath.computeNearestDistance(ks, kp))
                        assertDoubleParity(jPath.computePathCenterDistance(js, jp), kPath.computePathCenterDistance(ks, kp))
                        assertDoubleParity(jPath.computeOutsideDistance(js, jp), kPath.computeOutsideDistance(ks, kp))
                    }
                }
            }
        }
    }
}
