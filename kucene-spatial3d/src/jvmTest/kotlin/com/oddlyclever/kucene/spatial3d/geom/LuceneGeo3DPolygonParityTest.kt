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
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import org.apache.lucene.spatial3d.geom.DistanceStyle as JDistanceStyle
import org.apache.lucene.spatial3d.geom.GeoBBoxFactory as JGeoBBoxFactory
import org.apache.lucene.spatial3d.geom.GeoCircleFactory as JGeoCircleFactory
import org.apache.lucene.spatial3d.geom.GeoPoint as JGeoPoint
import org.apache.lucene.spatial3d.geom.GeoPolygon as JGeoPolygon
import org.apache.lucene.spatial3d.geom.GeoPolygonFactory as JGeoPolygonFactory
import org.apache.lucene.spatial3d.geom.LatLonBounds as JLatLonBounds
import org.apache.lucene.spatial3d.geom.PlanetModel as JPlanetModel
import org.apache.lucene.spatial3d.geom.XYZBounds as JXYZBounds

class LuceneGeo3DPolygonParityTest {
    private val models = listOf(
        PlanetModel.SPHERE to JPlanetModel.SPHERE,
        PlanetModel.WGS84 to JPlanetModel.WGS84,
    )

    private val distanceStyles = listOf(
        DistanceStyle.ARC to JDistanceStyle.ARC,
        DistanceStyle.LINEAR to JDistanceStyle.LINEAR,
        DistanceStyle.NORMAL to JDistanceStyle.NORMAL,
    )

    private fun toKuceneDesc(
        km: PlanetModel,
        rings: Pair<List<Pair<Double, Double>>, List<List<Pair<Double, Double>>>>,
    ): GeoPolygonFactory.PolygonDescription =
        GeoPolygonFactory.PolygonDescription(
            rings.first.map { (lat, lon) -> GeoPoint(km, lat, lon) },
            rings.second.map { hole ->
                GeoPolygonFactory.PolygonDescription(hole.map { (lat, lon) -> GeoPoint(km, lat, lon) })
            },
        )

    private fun toLuceneDesc(
        jm: JPlanetModel,
        rings: Pair<List<Pair<Double, Double>>, List<List<Pair<Double, Double>>>>,
    ): JGeoPolygonFactory.PolygonDescription =
        JGeoPolygonFactory.PolygonDescription(
            rings.first.map { (lat, lon) -> JGeoPoint(jm, lat, lon) },
            rings.second.map { hole ->
                JGeoPolygonFactory.PolygonDescription(hole.map { (lat, lon) -> JGeoPoint(jm, lat, lon) })
            },
        )

    private fun verifyPolygonParity(
        km: PlanetModel,
        jm: JPlanetModel,
        kPoly: GeoPolygon,
        jPoly: JGeoPolygon,
        probeCoords: List<Pair<Double, Double>>,
        kProbes: List<GeoAreaShape>,
        jProbes: List<org.apache.lucene.spatial3d.geom.GeoAreaShape>,
    ) {
        val kXyz = XYZBounds().also { kPoly.getBounds(it) }
        val jXyz = JXYZBounds().also { jPoly.getBounds(it) }
        assertEquals(jXyz.getMinimumX()!!, kXyz.getMinimumX()!!, 1e-11)
        assertEquals(jXyz.getMaximumX()!!, kXyz.getMaximumX()!!, 1e-11)
        assertEquals(jXyz.getMinimumY()!!, kXyz.getMinimumY()!!, 1e-11)
        assertEquals(jXyz.getMaximumY()!!, kXyz.getMaximumY()!!, 1e-11)
        assertEquals(jXyz.getMinimumZ()!!, kXyz.getMinimumZ()!!, 1e-11)
        assertEquals(jXyz.getMaximumZ()!!, kXyz.getMaximumZ()!!, 1e-11)

        val kLatLon = LatLonBounds().also { kPoly.getBounds(it) }
        val jLatLon = JLatLonBounds().also { jPoly.getBounds(it) }
        assertEquals(jLatLon.checkNoTopLatitudeBound(), kLatLon.checkNoTopLatitudeBound())
        assertEquals(jLatLon.checkNoBottomLatitudeBound(), kLatLon.checkNoBottomLatitudeBound())
        assertEquals(jLatLon.checkNoLongitudeBound(), kLatLon.checkNoLongitudeBound())
        if (!jLatLon.checkNoTopLatitudeBound()) {
            assertEquals(jLatLon.getMaxLatitude()!!, kLatLon.getMaxLatitude()!!, 1e-11)
        }
        if (!jLatLon.checkNoBottomLatitudeBound()) {
            assertEquals(jLatLon.getMinLatitude()!!, kLatLon.getMinLatitude()!!, 1e-11)
        }

        for (i in kProbes.indices) {
            assertEquals(jPoly.intersects(jProbes[i]), kPoly.intersects(kProbes[i]))
            assertEquals(jProbes[i].getRelationship(jPoly), kProbes[i].getRelationship(kPoly))
        }

        for ((lat, lon) in probeCoords) {
            val kp = GeoPoint(km, lat, lon)
            val jp = JGeoPoint(jm, lat, lon)
            assertEquals(jPoly.isWithin(jp), kPoly.isWithin(kp))
            for ((ks, js) in distanceStyles) {
                assertEquals(
                    jPoly.computeOutsideDistance(js, jp),
                    kPoly.computeOutsideDistance(ks, kp),
                    1e-11,
                )
            }
        }
    }

    @Test
    fun polygonsMatchLucene106() {
        val polySpecs = listOf(
            // Convex quad
            listOf(-0.2 to -0.2, -0.2 to 0.2, 0.2 to 0.2, 0.2 to -0.2) to emptyList(),
            // L-shape tiled composite
            listOf(
                0.0 to 0.0,
                0.0 to 0.4,
                0.15 to 0.4,
                0.15 to 0.15,
                0.4 to 0.15,
                0.4 to 0.0,
            ) to emptyList(),
            // Quad with hole
            listOf(-0.35 to -0.35, -0.35 to 0.35, 0.35 to 0.35, 0.35 to -0.35) to
                listOf(listOf(-0.12 to -0.12, 0.12 to -0.12, 0.12 to 0.12, -0.12 to 0.12)),
            // Pole-enclosing ring
            listOf(1.3 to 0.0, 1.3 to 1.5, 1.3 to 3.0, 1.3 to -1.5) to emptyList(),
            // Antimeridian crossing polygon
            listOf(-0.2 to 2.9, -0.2 to -2.9, 0.2 to -2.9, 0.2 to 2.9) to emptyList(),
            // Large >100 edge ring with hole (exercises GeoComplexPolygon)
            List(120) { i ->
                val a = 2.0 * PI * i / 120
                0.28 * sin(a) to 0.28 * cos(a)
            } to
                listOf(
                    List(40) { i ->
                        val a = -2.0 * PI * i / 40
                        0.09 * sin(a) to 0.09 * cos(a)
                    },
                ),
        )

        val rng = Random(13701)
        val probeCoords = buildList {
            add(0.0 to 0.0)
            add(0.05 to 0.05)
            add(0.2 to 0.2)
            add(0.3 to 0.3)
            add(0.0 to PI)
            add(1.45 to 0.5)
            add(-1.45 to 0.5)
            repeat(30) {
                add(rng.nextDouble(-1.4, 1.4) to rng.nextDouble(-3.0, 3.0))
            }
        }

        for ((km, jm) in models) {
            val kProbes = listOf(
                GeoCircleFactory.makeGeoCircle(km, 0.1, 0.1, 0.2),
                GeoBBoxFactory.makeGeoBBox(km, 0.4, -0.4, -0.4, 0.4),
            )
            val jProbes = listOf(
                JGeoCircleFactory.makeGeoCircle(jm, 0.1, 0.1, 0.2),
                JGeoBBoxFactory.makeGeoBBox(jm, 0.4, -0.4, -0.4, 0.4),
            )

            for (spec in polySpecs) {
                val kPoly = GeoPolygonFactory.makeGeoPolygon(km, toKuceneDesc(km, spec))!!
                val jPoly = JGeoPolygonFactory.makeGeoPolygon(jm, toLuceneDesc(jm, spec))!!
                verifyPolygonParity(km, jm, kPoly, jPoly, probeCoords, kProbes, jProbes)
            }

            // Direct makeGeoConvexPolygon / makeGeoConcavePolygon / makeLargeGeoPolygon parity
            val directRing = listOf(-0.2 to -0.2, -0.2 to 0.2, 0.2 to 0.2, 0.2 to -0.2)
            val kConvex = GeoPolygonFactory.makeGeoConvexPolygon(km, directRing.map { GeoPoint(km, it.first, it.second) })
            val jConvex = JGeoPolygonFactory.makeGeoConvexPolygon(jm, directRing.map { JGeoPoint(jm, it.first, it.second) })
            verifyPolygonParity(km, jm, kConvex, jConvex, probeCoords, kProbes, jProbes)

            val kConcave = GeoPolygonFactory.makeGeoConcavePolygon(km, directRing.map { GeoPoint(km, it.first, it.second) })
            val jConcave = JGeoPolygonFactory.makeGeoConcavePolygon(jm, directRing.map { JGeoPoint(jm, it.first, it.second) })
            verifyPolygonParity(km, jm, kConcave, jConcave, probeCoords, kProbes, jProbes)
        }
    }
}
