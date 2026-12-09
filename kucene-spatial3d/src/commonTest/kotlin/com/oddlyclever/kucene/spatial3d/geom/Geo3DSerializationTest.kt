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

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.EndOfFileException
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Geo3DSerializationTest {
    private val models = listOf(PlanetModel.SPHERE, PlanetModel.WGS84, PlanetModel.CLARKE_1866)

    @Test
    fun roundTripAllStandardObjects() {
        for (pm in models) {
            val pt1 = GeoPoint(pm, 0.1, -0.2)
            val pt2 = GeoPoint(pm, 0.1, 0.2)
            val pt3 = GeoPoint(pm, -0.15, 0.2)
            val pt4 = GeoPoint(pm, -0.15, -0.2)
            val outerQuad = listOf(
                GeoPoint(pm, -0.2, -0.2),
                GeoPoint(pm, -0.2, 0.2),
                GeoPoint(pm, 0.2, 0.2),
                GeoPoint(pm, 0.2, -0.2),
            )
            val s2Pts = outerQuad
            val concaveHole = GeoPolygonFactory.makeGeoConcavePolygon(
                pm,
                listOf(
                    GeoPoint(pm, -0.05, -0.05),
                    GeoPoint(pm, 0.05, -0.05),
                    GeoPoint(pm, 0.05, 0.05),
                    GeoPoint(pm, -0.05, 0.05),
                ),
            )
            val farConcaveQuad = listOf(
                GeoPoint(pm, 0.4, 0.4),
                GeoPoint(pm, 0.4, 0.6),
                GeoPoint(pm, 0.6, 0.6),
                GeoPoint(pm, 0.6, 0.4),
            )
            val nonConvex = listOf(
                GeoPoint(pm, 0.0, 0.0),
                GeoPoint(pm, 0.0, 0.4),
                GeoPoint(pm, 0.15, 0.4),
                GeoPoint(pm, 0.15, 0.15),
                GeoPoint(pm, 0.4, 0.15),
                GeoPoint(pm, 0.4, 0.0),
            )

            // Standalone types: 0 (GeoPoint), 35 (PlanetModel)
            val standalone = listOf<SerializableObject>(pt1, pm)
            for (obj in standalone) {
                val bytes = SerializableObject.writeObject(obj)
                val decoded = SerializableObject.readObject(bytes)
                assertEquals(obj, decoded)
                assertContentEquals(bytes, SerializableObject.writeObject(decoded))
            }

            // PlanetObject types covering codes 1..38 (excluding standalone 35 and 0)
            val planetObjects = listOf<PlanetObject>(
                // 1..26 (GeoBBox variants)
                GeoBBoxFactory.makeGeoBBox(pm, 0.4, 0.1, -0.3, 0.5),
                GeoBBoxFactory.makeGeoBBox(pm, 0.2, 0.2, 0.3, 0.3),
                GeoBBoxFactory.makeGeoBBox(pm, 0.2, 0.2, -0.3, 0.5),
                GeoBBoxFactory.makeGeoBBox(pm, 0.2, 0.2, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, -PI * 0.5, 0.3, 0.3),
                GeoBBoxFactory.makeGeoBBox(pm, 0.4, 0.1, 0.3, 0.3),
                GeoBBoxFactory.makeGeoBBox(pm, 0.4, 0.1, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, -PI * 0.5, -0.3, 0.5),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, 0.2, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, 0.2, -0.3, 0.5),
                GeoBBoxFactory.makeGeoBBox(pm, -0.2, -PI * 0.5, -PI, PI),
                GeoBBoxFactory.makeGeoBBox(pm, -0.2, -PI * 0.5, -0.3, 0.5),
                GeoBBoxFactory.makeGeoBBox(pm, 0.2, 0.2, 0.5, -0.5),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, -PI * 0.5, 0.5, -0.5),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, 0.2, 0.5, -0.5),
                GeoBBoxFactory.makeGeoBBox(pm, 0.4, 0.1, 0.5, -0.5),
                GeoBBoxFactory.makeGeoBBox(pm, -0.2, -PI * 0.5, 0.5, -0.5),
                GeoBBoxFactory.makeGeoBBox(pm, PI * 0.5, -PI * 0.5, -PI, PI),
                // Circles: 2, 37
                GeoCircleFactory.makeGeoCircle(pm, 0.2, -0.3, 0.15),
                GeoCircleFactory.makeExactGeoCircle(pm, 0.2, -0.3, 0.15, 0.001),
                // Paths: 3, 36
                GeoPathFactory.makeGeoPath(pm, 0.05, arrayOf(pt1, pt2, pt3)),
                GeoPathFactory.makeGeoPath(pm, 0.0, arrayOf(pt1, pt2, pt3)),
                // Polygons: 4, 5, 6, 7, 38
                GeoPolygonFactory.makeGeoConvexPolygon(pm, outerQuad, listOf(concaveHole)),
                GeoPolygonFactory.makeGeoConcavePolygon(pm, farConcaveQuad, listOf(concaveHole)),
                GeoPolygonFactory.makeLargeGeoPolygon(
                    pm,
                    listOf(GeoPolygonFactory.PolygonDescription(outerQuad)),
                ),
                assertNotNull(GeoPolygonFactory.makeGeoPolygon(pm, nonConvex)),
                GeoS2ShapeFactory.makeGeoS2Shape(pm, s2Pts[0], s2Pts[1], s2Pts[2], s2Pts[3]),
                // Composites: 8, 9
                GeoCompositeMembershipShape(pm).apply {
                    addShape(GeoCircleFactory.makeGeoCircle(pm, 0.2, 0.3, 0.1))
                    addShape(GeoBBoxFactory.makeGeoBBox(pm, 0.4, 0.1, -0.3, 0.5))
                },
                GeoCompositeAreaShape(pm).apply {
                    addShape(GeoCircleFactory.makeGeoCircle(pm, -0.2, 0.3, 0.1))
                    addShape(GeoBBoxFactory.makeGeoBBox(pm, 0.4, 0.1, -0.3, 0.5))
                },
                // XYZSolids: 27..34
                XYZSolidFactory.makeXYZSolid(pm, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0),
                XYZSolidFactory.makeXYZSolid(pm, 0.5, 0.5, 0.0, 0.0, -0.3, 0.3),
                XYZSolidFactory.makeXYZSolid(pm, 0.5, 0.5, -0.3, 0.3, 0.0, 0.0),
                XYZSolidFactory.makeXYZSolid(pm, 0.5, 0.5, -0.3, 0.3, -0.3, 0.3),
                XYZSolidFactory.makeXYZSolid(pm, -0.3, 0.3, 0.5, 0.5, 0.0, 0.0),
                XYZSolidFactory.makeXYZSolid(pm, -0.3, 0.3, 0.5, 0.5, -0.3, 0.3),
                XYZSolidFactory.makeXYZSolid(pm, -0.3, 0.3, -0.3, 0.3, 0.5, 0.5),
                XYZSolidFactory.makeXYZSolid(pm, -0.3, 0.3, -0.3, 0.3, -0.3, 0.3),
            )

            for (obj in planetObjects) {
                val bytes = SerializableObject.writePlanetObject(obj)
                val decoded = SerializableObject.readPlanetObject(bytes)
                assertEquals(obj, decoded)
                assertContentEquals(bytes, SerializableObject.writePlanetObject(decoded))
            }
        }
    }

    @Test
    fun internalEdgeSetBitSetWireFormat() {
        val empty = InternalEdgeSet()
        assertContentEquals(ByteArray(0), empty.toByteArray())
        assertEquals(empty, InternalEdgeSet.fromByteArray(empty.toByteArray()))

        val edgeSet = InternalEdgeSet()
        edgeSet.set(0)
        edgeSet.set(7)
        edgeSet.set(8)
        edgeSet.set(65)
        edgeSet.set(70)
        edgeSet.set(70, false)
        val raw = edgeSet.toByteArray()
        assertEquals(9, raw.size)
        val restored = InternalEdgeSet.fromByteArray(raw)
        assertEquals(edgeSet, restored)
        assertTrue(restored.get(0))
        assertTrue(restored.get(7))
        assertTrue(restored.get(8))
        assertTrue(restored.get(65))
        assertFalse(restored.get(70))
    }

    @Test
    fun primitiveHelpersAndErrorHandling() {
        val out = ByteArrayDataOutput()
        SerializableObject.writeBoolean(out, true)
        SerializableObject.writeBoolean(out, false)
        SerializableObject.writeInt(out, 0x12345678)
        SerializableObject.writeLong(out, -0x123456789ABCDEF0L)
        SerializableObject.writeDouble(out, 3.141592653589793)
        SerializableObject.writeByteArray(out, byteArrayOf(1, 2, 3))
        SerializableObject.writeString(out, "spatial3d-wire")

        val input = ByteArrayDataInput(out.toByteArray())
        assertTrue(SerializableObject.readBoolean(input))
        assertFalse(SerializableObject.readBoolean(input))
        assertEquals(0x12345678, SerializableObject.readInt(input))
        assertEquals(-0x123456789ABCDEF0L, SerializableObject.readLong(input))
        assertEquals(3.141592653589793, SerializableObject.readDouble(input))
        assertContentEquals(byteArrayOf(1, 2, 3), SerializableObject.readByteArray(input))
        assertEquals("spatial3d-wire", SerializableObject.readString(input))

        // Standalone custom PlanetModel round-trip
        val customModel = PlanetModel(1.2, 0.9)
        assertEquals(customModel, SerializableObject.readObject(SerializableObject.writeObject(customModel)))

        // Unknown standard code
        val badCodeOut = ByteArrayDataOutput()
        SerializableObject.writeBoolean(badCodeOut, true)
        badCodeOut.writeByte(99)
        assertFailsWith<IllegalArgumentException> {
            SerializableObject.readObject(PlanetModel.WGS84, badCodeOut.toByteArray())
        }

        // readPlanetObject rejecting non-PlanetObject (GeoPoint)
        val notPlanetOut = ByteArrayDataOutput()
        PlanetModel.WGS84.write(notPlanetOut)
        SerializableObject.writeObject(notPlanetOut, GeoPoint(PlanetModel.WGS84, 0.1, 0.2))
        assertFailsWith<IllegalArgumentException> {
            SerializableObject.readPlanetObject(notPlanetOut.toByteArray())
        }

        // Truncated input raises EndOfFileException
        val valid = SerializableObject.writePlanetObject(GeoCircleFactory.makeGeoCircle(PlanetModel.WGS84, 0.1, 0.2, 0.1))
        assertFailsWith<EndOfFileException> {
            SerializableObject.readPlanetObject(valid.copyOf(valid.size - 1))
        }
    }
}
