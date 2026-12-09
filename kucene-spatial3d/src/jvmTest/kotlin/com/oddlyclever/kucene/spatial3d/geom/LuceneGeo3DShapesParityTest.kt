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
import org.apache.lucene.spatial3d.geom.DistanceStyle as JDistanceStyle
import org.apache.lucene.spatial3d.geom.GeoBBoxFactory as JGeoBBoxFactory
import org.apache.lucene.spatial3d.geom.GeoCircleFactory as JGeoCircleFactory
import org.apache.lucene.spatial3d.geom.GeoCompositeAreaShape as JGeoCompositeAreaShape
import org.apache.lucene.spatial3d.geom.GeoPoint as JGeoPoint
import org.apache.lucene.spatial3d.geom.GeoS2ShapeFactory as JGeoS2ShapeFactory
import org.apache.lucene.spatial3d.geom.LatLonBounds as JLatLonBounds
import org.apache.lucene.spatial3d.geom.PlanetModel as JPlanetModel
import org.apache.lucene.spatial3d.geom.XYZBounds as JXYZBounds
import org.apache.lucene.spatial3d.geom.XYZSolidFactory as JXYZSolidFactory

class LuceneGeo3DShapesParityTest {
    private val models = listOf(
        PlanetModel.SPHERE to JPlanetModel.SPHERE,
        PlanetModel.WGS84 to JPlanetModel.WGS84,
    )

    @Test
    fun geoBBoxVariantsMatchLucene() {
        val specs = listOf(
            doubleArrayOf(PI * 0.5, -PI * 0.5, -PI, PI),
            doubleArrayOf(0.5, -0.3, -0.4, 0.6),
            doubleArrayOf(0.4, -0.2, -2.0, 2.2),
            doubleArrayOf(PI * 0.5, 0.4, -0.5, 0.5),
            doubleArrayOf(PI * 0.5, 0.4, -2.5, 2.5),
            doubleArrayOf(-0.4, -PI * 0.5, -0.5, 0.5),
            doubleArrayOf(-0.4, -PI * 0.5, -2.5, 2.5),
            doubleArrayOf(0.5, -0.5, -PI, PI),
            doubleArrayOf(PI * 0.5, 0.3, -PI, PI),
            doubleArrayOf(-0.3, -PI * 0.5, -PI, PI),
            doubleArrayOf(PI * 0.5, -PI * 0.5, 0.2, 0.8),
            doubleArrayOf(PI * 0.5, -PI * 0.5, -2.0, 2.0),
            doubleArrayOf(0.3, 0.3, 0.2, 0.8),
            doubleArrayOf(0.3, 0.3, -2.0, 2.0),
            doubleArrayOf(0.5, -0.2, 0.4, 0.4),
            doubleArrayOf(0.3, 0.3, -PI, PI),
            doubleArrayOf(PI * 0.5, -PI * 0.5, 0.4, 0.4),
            doubleArrayOf(0.3, 0.3, 0.4, 0.4),
        )

        val rng = Random(13501)
        val probeCoords = List(30) {
            rng.nextDouble(-1.45, 1.45) to rng.nextDouble(-3.0, 3.0)
        }

        for ((km, jm) in models) {
            val kCircle = GeoCircleFactory.makeGeoCircle(km, 0.2, 0.3, 0.35)
            val jCircle = JGeoCircleFactory.makeGeoCircle(jm, 0.2, 0.3, 0.35)

            for (s in specs) {
                val kb = GeoBBoxFactory.makeGeoBBox(km, s[0], s[1], s[2], s[3])
                val jb = JGeoBBoxFactory.makeGeoBBox(jm, s[0], s[1], s[2], s[3])

                assertEquals(jb.radius, kb.getRadius(), 1e-14)
                assertEquals(jb.center.x, kb.getCenter().x, 1e-14)
                assertEquals(jb.center.y, kb.getCenter().y, 1e-14)
                assertEquals(jb.center.z, kb.getCenter().z, 1e-14)
                assertEquals(jb.getRelationship(jCircle), kb.getRelationship(kCircle))

                for ((lat, lon) in probeCoords) {
                    val kp = GeoPoint(km, lat, lon)
                    val jp = JGeoPoint(jm, lat, lon)
                    assertEquals(jb.isWithin(jp), kb.isWithin(kp))
                    assertEquals(
                        jb.computeOutsideDistance(JDistanceStyle.ARC, jp),
                        kb.computeOutsideDistance(DistanceStyle.ARC, kp),
                        1e-13,
                    )
                    assertEquals(
                        jb.computeOutsideDistance(JDistanceStyle.LINEAR, jp),
                        kb.computeOutsideDistance(DistanceStyle.LINEAR, kp),
                        1e-13,
                    )
                }

                val kXyz = XYZBounds()
                val jXyz = JXYZBounds()
                kb.getBounds(kXyz)
                jb.getBounds(jXyz)
                assertEquals(jXyz.minimumX, kXyz.getMinimumX())
                assertEquals(jXyz.maximumX, kXyz.getMaximumX())
                assertEquals(jXyz.minimumY, kXyz.getMinimumY())
                assertEquals(jXyz.maximumY, kXyz.getMaximumY())
                assertEquals(jXyz.minimumZ, kXyz.getMinimumZ())
                assertEquals(jXyz.maximumZ, kXyz.getMaximumZ())

                val kLatLon = LatLonBounds()
                val jLatLon = JLatLonBounds()
                kb.getBounds(kLatLon)
                jb.getBounds(jLatLon)
                assertEquals(jLatLon.minLatitude, kLatLon.getMinLatitude())
                assertEquals(jLatLon.maxLatitude, kLatLon.getMaxLatitude())
                assertEquals(jLatLon.leftLongitude, kLatLon.getLeftLongitude())
                assertEquals(jLatLon.rightLongitude, kLatLon.getRightLongitude())
            }
        }
    }

    @Test
    fun circlesS2XYZSolidsAndCompositesMatchLucene() {
        val rng = Random(13502)
        val probeCoords = List(40) {
            rng.nextDouble(-1.45, 1.45) to rng.nextDouble(-3.0, 3.0)
        }

        for ((km, jm) in models) {
            val kStdCircle = GeoCircleFactory.makeGeoCircle(km, 0.3, -0.7, 0.4)
            val jStdCircle = JGeoCircleFactory.makeGeoCircle(jm, 0.3, -0.7, 0.4)
            val kExactCircle = GeoCircleFactory.makeExactGeoCircle(km, 0.3, -0.7, 0.25, 1e-5)
            val jExactCircle = JGeoCircleFactory.makeExactGeoCircle(jm, 0.3, -0.7, 0.25, 1e-5)

            val kS2 = GeoS2ShapeFactory.makeGeoS2Shape(
                km,
                GeoPoint(km, 0.1, -0.9),
                GeoPoint(km, 0.1, -0.5),
                GeoPoint(km, 0.5, -0.5),
                GeoPoint(km, 0.5, -0.9),
            )
            val jS2 = JGeoS2ShapeFactory.makeGeoS2Shape(
                jm,
                JGeoPoint(jm, 0.1, -0.9),
                JGeoPoint(jm, 0.1, -0.5),
                JGeoPoint(jm, 0.5, -0.5),
                JGeoPoint(jm, 0.5, -0.9),
            )

            val kComp = GeoCompositeAreaShape(km).apply {
                addShape(kStdCircle)
                addShape(kS2)
            }
            val jComp = JGeoCompositeAreaShape(jm).apply {
                addShape(jStdCircle)
                addShape(jS2)
            }

            for ((lat, lon) in probeCoords) {
                val kp = GeoPoint(km, lat, lon)
                val jp = JGeoPoint(jm, lat, lon)
                assertEquals(jStdCircle.isWithin(jp), kStdCircle.isWithin(kp))
                assertEquals(jExactCircle.isWithin(jp), kExactCircle.isWithin(kp))
                assertEquals(jS2.isWithin(jp), kS2.isWithin(kp))
                assertEquals(jComp.isWithin(jp), kComp.isWithin(kp))
                assertEquals(
                    jStdCircle.computeDistance(JDistanceStyle.ARC, jp),
                    kStdCircle.computeDistance(DistanceStyle.ARC, kp),
                    1e-13,
                )
                assertEquals(
                    jExactCircle.computeOutsideDistance(JDistanceStyle.LINEAR, jp),
                    kExactCircle.computeOutsideDistance(DistanceStyle.LINEAR, kp),
                    1e-13,
                )
                assertEquals(
                    jComp.computeOutsideDistance(JDistanceStyle.ARC, jp),
                    kComp.computeOutsideDistance(DistanceStyle.ARC, kp),
                    1e-13,
                )
            }

            val kXyz = XYZBounds()
            val jXyz = JXYZBounds()
            kExactCircle.getBounds(kXyz)
            jExactCircle.getBounds(jXyz)
            val kSolid = XYZSolidFactory.makeXYZSolid(km, kXyz)
            val jSolid = JXYZSolidFactory.makeXYZSolid(jm, jXyz)
            assertEquals(jSolid.getRelationship(jExactCircle), kSolid.getRelationship(kExactCircle))
            assertEquals(jSolid.getRelationship(jS2), kSolid.getRelationship(kS2))
            assertEquals(jComp.getRelationship(jExactCircle), kComp.getRelationship(kExactCircle))

            val solidBoxes = listOf(
                doubleArrayOf(0.5, 0.5, -0.5, 0.5, -0.5, 0.5),
                doubleArrayOf(-0.5, 0.5, 0.5, 0.5, -0.5, 0.5),
                doubleArrayOf(-0.5, 0.5, -0.5, 0.5, 0.5, 0.5),
                doubleArrayOf(-0.9, 0.9, 0.2, 0.2, 0.1, 0.1),
                doubleArrayOf(0.2, 0.2, -0.9, 0.9, 0.1, 0.1),
                doubleArrayOf(0.2, 0.2, 0.1, 0.1, -0.9, 0.9),
                doubleArrayOf(0.3, 0.3, 0.2, 0.2, 0.1, 0.1),
            )
            for (sb in solidBoxes) {
                val ks = XYZSolidFactory.makeXYZSolid(km, sb[0], sb[1], sb[2], sb[3], sb[4], sb[5])
                val js = JXYZSolidFactory.makeXYZSolid(jm, sb[0], sb[1], sb[2], sb[3], sb[4], sb[5])
                assertEquals(js.getRelationship(jStdCircle), ks.getRelationship(kStdCircle))
                assertEquals(js.getRelationship(jS2), ks.getRelationship(kS2))
            }
        }
    }
}
