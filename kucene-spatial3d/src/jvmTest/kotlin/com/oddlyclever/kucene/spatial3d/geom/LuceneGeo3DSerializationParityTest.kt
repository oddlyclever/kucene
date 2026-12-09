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

import com.oddlyclever.kucene.store.ByteArrayDataOutput
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.apache.lucene.spatial3d.geom.GeoAreaShape as JGeoAreaShape
import org.apache.lucene.spatial3d.geom.GeoBBoxFactory as JGeoBBoxFactory
import org.apache.lucene.spatial3d.geom.GeoCircleFactory as JGeoCircleFactory
import org.apache.lucene.spatial3d.geom.GeoCompositeAreaShape as JGeoCompositeAreaShape
import org.apache.lucene.spatial3d.geom.GeoCompositeMembershipShape as JGeoCompositeMembershipShape
import org.apache.lucene.spatial3d.geom.GeoPathFactory as JGeoPathFactory
import org.apache.lucene.spatial3d.geom.GeoPoint as JGeoPoint
import org.apache.lucene.spatial3d.geom.GeoPolygon as JGeoPolygon
import org.apache.lucene.spatial3d.geom.GeoPolygonFactory as JGeoPolygonFactory
import org.apache.lucene.spatial3d.geom.GeoS2ShapeFactory as JGeoS2ShapeFactory
import org.apache.lucene.spatial3d.geom.PlanetModel as JPlanetModel
import org.apache.lucene.spatial3d.geom.PlanetObject as JPlanetObject
import org.apache.lucene.spatial3d.geom.SerializableObject as JSerializableObject
import org.apache.lucene.spatial3d.geom.XYZSolidFactory as JXYZSolidFactory

class LuceneGeo3DSerializationParityTest {
    private val models = listOf(
        PlanetModel.SPHERE to JPlanetModel.SPHERE,
        PlanetModel.WGS84 to JPlanetModel.WGS84,
    )

    private fun luceneBytes(obj: JSerializableObject, asPlanetObject: Boolean): ByteArray {
        val baos = ByteArrayOutputStream()
        if (asPlanetObject) {
            JSerializableObject.writePlanetObject(baos, obj as JPlanetObject)
        } else {
            JSerializableObject.writeObject(baos, obj)
        }
        return baos.toByteArray()
    }

    private fun luceneRead(bytes: ByteArray, asPlanetObject: Boolean): JSerializableObject {
        val bais = ByteArrayInputStream(bytes)
        return if (asPlanetObject) {
            JSerializableObject.readPlanetObject(bais)
        } else {
            JSerializableObject.readObject(bais)
        }
    }

    private fun assertWireParityPlanetObject(kObj: PlanetObject, jObj: JPlanetObject) {
        val kBytes = SerializableObject.writePlanetObject(kObj)
        val jBytes = luceneBytes(jObj, asPlanetObject = true)
        assertContentEquals(jBytes, kBytes, "Wire bytes mismatch for $kObj vs $jObj")

        // Lucene -> Kucene
        val kFromJ = SerializableObject.readPlanetObject(jBytes)
        assertEquals(kObj, kFromJ)
        assertContentEquals(jBytes, SerializableObject.writePlanetObject(kFromJ))

        // Kucene -> Lucene
        val jFromK = luceneRead(kBytes, asPlanetObject = true)
        assertEquals(jObj, jFromK)
    }

    private fun assertWireParityStandalone(kObj: SerializableObject, jObj: JSerializableObject) {
        val kBytes = SerializableObject.writeObject(kObj)
        val jBytes = luceneBytes(jObj, asPlanetObject = false)
        assertContentEquals(jBytes, kBytes, "Wire bytes mismatch for $kObj vs $jObj")

        val kFromJ = SerializableObject.readObject(jBytes)
        assertEquals(kObj, kFromJ)
        assertContentEquals(jBytes, SerializableObject.writeObject(kFromJ))

        val jFromK = luceneRead(kBytes, asPlanetObject = false)
        assertEquals(jObj, jFromK)
    }

    @Test
    fun bidirectionalByteParityAll39StandardObjects() {
        val coveredCodes = HashSet<Int>()

        for ((km, jm) in models) {
            val kPt1 = GeoPoint(km, 0.1, -0.2)
            val kPt2 = GeoPoint(km, 0.1, 0.2)
            val kPt3 = GeoPoint(km, -0.15, 0.2)
            val kPt4 = GeoPoint(km, -0.15, -0.2)
            val jPt1 = JGeoPoint(jm, 0.1, -0.2)
            val jPt2 = JGeoPoint(jm, 0.1, 0.2)
            val jPt3 = JGeoPoint(jm, -0.15, 0.2)
            val jPt4 = JGeoPoint(jm, -0.15, -0.2)

            // 0: GeoPoint, 35: PlanetModel
            val standalones: List<Pair<SerializableObject, JSerializableObject>> = listOf(
                kPt1 to jPt1,
                km to jm,
            )
            for ((kObj, jObj) in standalones) {
                coveredCodes.add(StandardObjects.codeFor(kObj)!!)
                assertWireParityStandalone(kObj, jObj)
            }

            val kConcaveHole = GeoPolygonFactory.makeGeoConcavePolygon(
                km,
                listOf(
                    GeoPoint(km, -0.05, -0.05),
                    GeoPoint(km, 0.05, -0.05),
                    GeoPoint(km, 0.05, 0.05),
                    GeoPoint(km, -0.05, 0.05),
                ),
            )
            val jConcaveHole = JGeoPolygonFactory.makeGeoConcavePolygon(
                jm,
                listOf(
                    JGeoPoint(jm, -0.05, -0.05),
                    JGeoPoint(jm, 0.05, -0.05),
                    JGeoPoint(jm, 0.05, 0.05),
                    JGeoPoint(jm, -0.05, 0.05),
                ),
            )

            val farCoords = listOf(
                0.4 to 0.4,
                0.4 to 0.6,
                0.6 to 0.6,
                0.6 to 0.4,
            )

            val nonConvexCoords = listOf(
                0.0 to 0.0,
                0.0 to 0.4,
                0.15 to 0.4,
                0.15 to 0.15,
                0.4 to 0.15,
                0.4 to 0.0,
            )

            val s2Coords = listOf(
                -0.2 to -0.2,
                -0.2 to 0.2,
                0.2 to 0.2,
                0.2 to -0.2,
            )

            val pairs: List<Pair<PlanetObject, JPlanetObject>> = listOf(
                // 1..26: GeoBBox variants
                GeoBBoxFactory.makeGeoBBox(km, 0.4, 0.1, -0.3, 0.5) to
                    JGeoBBoxFactory.makeGeoBBox(jm, 0.4, 0.1, -0.3, 0.5),
                GeoBBoxFactory.makeGeoBBox(km, 0.2, 0.2, 0.3, 0.3) to
                    JGeoBBoxFactory.makeGeoBBox(jm, 0.2, 0.2, 0.3, 0.3),
                GeoBBoxFactory.makeGeoBBox(km, 0.2, 0.2, -0.3, 0.5) to
                    JGeoBBoxFactory.makeGeoBBox(jm, 0.2, 0.2, -0.3, 0.5),
                GeoBBoxFactory.makeGeoBBox(km, 0.2, 0.2, -PI, PI) to
                    JGeoBBoxFactory.makeGeoBBox(jm, 0.2, 0.2, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(km, PI * 0.5, -PI * 0.5, 0.3, 0.3) to
                    JGeoBBoxFactory.makeGeoBBox(jm, PI * 0.5, -PI * 0.5, 0.3, 0.3),
                GeoBBoxFactory.makeGeoBBox(km, 0.4, 0.1, 0.3, 0.3) to
                    JGeoBBoxFactory.makeGeoBBox(jm, 0.4, 0.1, 0.3, 0.3),
                GeoBBoxFactory.makeGeoBBox(km, 0.4, 0.1, -PI, PI) to
                    JGeoBBoxFactory.makeGeoBBox(jm, 0.4, 0.1, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(km, PI * 0.5, -PI * 0.5, -0.3, 0.5) to
                    JGeoBBoxFactory.makeGeoBBox(jm, PI * 0.5, -PI * 0.5, -0.3, 0.5),
                GeoBBoxFactory.makeGeoBBox(km, PI * 0.5, 0.2, -PI, PI) to
                    JGeoBBoxFactory.makeGeoBBox(jm, PI * 0.5, 0.2, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(km, PI * 0.5, 0.2, -0.3, 0.5) to
                    JGeoBBoxFactory.makeGeoBBox(jm, PI * 0.5, 0.2, -0.3, 0.5),
                GeoBBoxFactory.makeGeoBBox(km, -0.2, -PI * 0.5, -PI, PI) to
                    JGeoBBoxFactory.makeGeoBBox(jm, -0.2, -PI * 0.5, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(km, -0.2, -PI * 0.5, -0.3, 0.5) to
                    JGeoBBoxFactory.makeGeoBBox(jm, -0.2, -PI * 0.5, -0.3, 0.5),
                GeoBBoxFactory.makeGeoBBox(km, 0.2, 0.2, 0.5, -0.5) to
                    JGeoBBoxFactory.makeGeoBBox(jm, 0.2, 0.2, 0.5, -0.5),
                GeoBBoxFactory.makeGeoBBox(km, PI * 0.5, -PI * 0.5, 0.5, -0.5) to
                    JGeoBBoxFactory.makeGeoBBox(jm, PI * 0.5, -PI * 0.5, 0.5, -0.5),
                GeoBBoxFactory.makeGeoBBox(km, PI * 0.5, 0.2, 0.5, -0.5) to
                    JGeoBBoxFactory.makeGeoBBox(jm, PI * 0.5, 0.2, 0.5, -0.5),
                GeoBBoxFactory.makeGeoBBox(km, 0.4, 0.1, 0.5, -0.5) to
                    JGeoBBoxFactory.makeGeoBBox(jm, 0.4, 0.1, 0.5, -0.5),
                GeoBBoxFactory.makeGeoBBox(km, -0.2, -PI * 0.5, 0.5, -0.5) to
                    JGeoBBoxFactory.makeGeoBBox(jm, -0.2, -PI * 0.5, 0.5, -0.5),
                GeoBBoxFactory.makeGeoBBox(km, PI * 0.5, -PI * 0.5, -PI, PI) to
                    JGeoBBoxFactory.makeGeoBBox(jm, PI * 0.5, -PI * 0.5, -PI, PI),
                // 2, 37: Circles
                GeoCircleFactory.makeGeoCircle(km, 0.2, -0.3, 0.15) to
                    JGeoCircleFactory.makeGeoCircle(jm, 0.2, -0.3, 0.15),
                GeoCircleFactory.makeExactGeoCircle(km, 0.2, -0.3, 0.15, 0.001) to
                    JGeoCircleFactory.makeExactGeoCircle(jm, 0.2, -0.3, 0.15, 0.001),
                // 3, 36: Paths
                GeoPathFactory.makeGeoPath(km, 0.05, arrayOf(kPt1, kPt2, kPt3)) to
                    JGeoPathFactory.makeGeoPath(jm, 0.05, arrayOf(jPt1, jPt2, jPt3)),
                GeoPathFactory.makeGeoPath(km, 0.0, arrayOf(kPt1, kPt2, kPt3)) to
                    JGeoPathFactory.makeGeoPath(jm, 0.0, arrayOf(jPt1, jPt2, jPt3)),
                // 4, 5, 6, 7, 38: Polygons
                GeoPolygonFactory.makeGeoConvexPolygon(
                    km,
                    s2Coords.map { (lat, lon) -> GeoPoint(km, lat, lon) },
                    listOf(kConcaveHole),
                ) to JGeoPolygonFactory.makeGeoConvexPolygon(
                    jm,
                    s2Coords.map { (lat, lon) -> JGeoPoint(jm, lat, lon) },
                    listOf(jConcaveHole),
                ),
                GeoPolygonFactory.makeGeoConcavePolygon(
                    km,
                    farCoords.map { (lat, lon) -> GeoPoint(km, lat, lon) },
                    listOf(kConcaveHole),
                ) to JGeoPolygonFactory.makeGeoConcavePolygon(
                    jm,
                    farCoords.map { (lat, lon) -> JGeoPoint(jm, lat, lon) },
                    listOf(jConcaveHole),
                ),
                GeoPolygonFactory.makeLargeGeoPolygon(
                    km,
                    listOf(GeoPolygonFactory.PolygonDescription(listOf(kPt1, kPt2, kPt3, kPt4))),
                ) to JGeoPolygonFactory.makeLargeGeoPolygon(
                    jm,
                    listOf(JGeoPolygonFactory.PolygonDescription(listOf(jPt1, jPt2, jPt3, jPt4))),
                ),
                assertNotNull(
                    GeoPolygonFactory.makeGeoPolygon(
                        km,
                        nonConvexCoords.map { (lat, lon) -> GeoPoint(km, lat, lon) },
                    ),
                ) to assertNotNull(
                    JGeoPolygonFactory.makeGeoPolygon(
                        jm,
                        nonConvexCoords.map { (lat, lon) -> JGeoPoint(jm, lat, lon) },
                    ),
                ),
                GeoS2ShapeFactory.makeGeoS2Shape(
                    km,
                    GeoPoint(km, s2Coords[0].first, s2Coords[0].second),
                    GeoPoint(km, s2Coords[1].first, s2Coords[1].second),
                    GeoPoint(km, s2Coords[2].first, s2Coords[2].second),
                    GeoPoint(km, s2Coords[3].first, s2Coords[3].second),
                ) to JGeoS2ShapeFactory.makeGeoS2Shape(
                    jm,
                    JGeoPoint(jm, s2Coords[0].first, s2Coords[0].second),
                    JGeoPoint(jm, s2Coords[1].first, s2Coords[1].second),
                    JGeoPoint(jm, s2Coords[2].first, s2Coords[2].second),
                    JGeoPoint(jm, s2Coords[3].first, s2Coords[3].second),
                ),
                // 8, 9: Composites
                GeoCompositeMembershipShape(km).apply {
                    addShape(GeoCircleFactory.makeGeoCircle(km, 0.2, 0.3, 0.1))
                    addShape(GeoBBoxFactory.makeGeoBBox(km, 0.4, 0.1, -0.3, 0.5))
                } to JGeoCompositeMembershipShape(jm).apply {
                    addShape(JGeoCircleFactory.makeGeoCircle(jm, 0.2, 0.3, 0.1))
                    addShape(JGeoBBoxFactory.makeGeoBBox(jm, 0.4, 0.1, -0.3, 0.5))
                },
                GeoCompositeAreaShape(km).apply {
                    addShape(GeoCircleFactory.makeGeoCircle(km, -0.2, 0.3, 0.1))
                    addShape(GeoBBoxFactory.makeGeoBBox(km, 0.4, 0.1, -0.3, 0.5) as GeoAreaShape)
                } to JGeoCompositeAreaShape(jm).apply {
                    addShape(JGeoCircleFactory.makeGeoCircle(jm, -0.2, 0.3, 0.1))
                    addShape(JGeoBBoxFactory.makeGeoBBox(jm, 0.4, 0.1, -0.3, 0.5) as JGeoAreaShape)
                },
                // 27..34: XYZSolids
                XYZSolidFactory.makeXYZSolid(km, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0) to
                    JXYZSolidFactory.makeXYZSolid(jm, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0),
                XYZSolidFactory.makeXYZSolid(km, 0.5, 0.5, 0.0, 0.0, -0.3, 0.3) to
                    JXYZSolidFactory.makeXYZSolid(jm, 0.5, 0.5, 0.0, 0.0, -0.3, 0.3),
                XYZSolidFactory.makeXYZSolid(km, 0.5, 0.5, -0.3, 0.3, 0.0, 0.0) to
                    JXYZSolidFactory.makeXYZSolid(jm, 0.5, 0.5, -0.3, 0.3, 0.0, 0.0),
                XYZSolidFactory.makeXYZSolid(km, 0.5, 0.5, -0.3, 0.3, -0.3, 0.3) to
                    JXYZSolidFactory.makeXYZSolid(jm, 0.5, 0.5, -0.3, 0.3, -0.3, 0.3),
                XYZSolidFactory.makeXYZSolid(km, -0.3, 0.3, 0.5, 0.5, 0.0, 0.0) to
                    JXYZSolidFactory.makeXYZSolid(jm, -0.3, 0.3, 0.5, 0.5, 0.0, 0.0),
                XYZSolidFactory.makeXYZSolid(km, -0.3, 0.3, 0.5, 0.5, -0.3, 0.3) to
                    JXYZSolidFactory.makeXYZSolid(jm, -0.3, 0.3, 0.5, 0.5, -0.3, 0.3),
                XYZSolidFactory.makeXYZSolid(km, -0.3, 0.3, -0.3, 0.3, 0.5, 0.5) to
                    JXYZSolidFactory.makeXYZSolid(jm, -0.3, 0.3, -0.3, 0.3, 0.5, 0.5),
                XYZSolidFactory.makeXYZSolid(km, -0.3, 0.3, -0.3, 0.3, -0.3, 0.3) to
                    JXYZSolidFactory.makeXYZSolid(jm, -0.3, 0.3, -0.3, 0.3, -0.3, 0.3),
            )

            for ((kObj, jObj) in pairs) {
                coveredCodes.add(StandardObjects.codeFor(kObj)!!)
                assertWireParityPlanetObject(kObj, jObj)
            }
        }

        // Verify all 39 standard codes 0..38 were tested
        assertEquals((0..38).toSet(), coveredCodes)

        // Verify non-standard class-name fallback decoding against Lucene class name header
        val out = ByteArrayDataOutput()
        SerializableObject.writeBoolean(out, false)
        SerializableObject.writeString(out, "org.apache.lucene.spatial3d.geom.GeoWorld")
        GeoWorld(PlanetModel.WGS84).write(out)
        assertEquals(GeoWorld(PlanetModel.WGS84), SerializableObject.readObject(PlanetModel.WGS84, out.toByteArray()))
    }
}
