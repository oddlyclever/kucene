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
package com.oddlyclever.kucene.spatial3d

import com.oddlyclever.kucene.spatial3d.geom.DistanceStyle
import com.oddlyclever.kucene.spatial3d.geom.GeoArea
import com.oddlyclever.kucene.spatial3d.geom.GeoBBoxFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoCircleFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoCompositePolygon
import com.oddlyclever.kucene.spatial3d.geom.GeoPoint
import com.oddlyclever.kucene.spatial3d.geom.GeoPolygon
import com.oddlyclever.kucene.spatial3d.geom.GeoPolygonFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoShape
import com.oddlyclever.kucene.spatial3d.geom.PlanetModel
import com.oddlyclever.kucene.spatial3d.geom.SerializableObject
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Spatial3DGapClosureTest {
    @Test
    fun geo3DDocValuesFieldConstructorsSetLocationValueAndToString() {
        val p1 = GeoPoint(PlanetModel.WGS84, 0.4, -0.8)
        val p2 = GeoPoint(PlanetModel.WGS84, -0.3, 1.1)

        val field = Geo3DDocValuesField("loc", p1)
        assertEquals("loc", field.name)
        assertEquals(PlanetModel.WGS84, field.planetModel)
        assertEquals(Geo3DDocValuesField.encodePoint(p1, PlanetModel.WGS84), field.encodedValue)
        assertEquals(field.encodedValue, field.toDocValuesField().numericValue)
        assertTrue(field.toString().startsWith("Geo3DDocValuesField <loc:"))
        assertTrue(field.toString().endsWith(">"))

        field.setLocationValue(p2)
        assertEquals(Geo3DDocValuesField.encodePoint(p2, PlanetModel.WGS84), field.encodedValue)

        val xyzField = Geo3DDocValuesField("xyz", p1.x, p1.y, p1.z, PlanetModel.SPHERE)
        assertEquals(Geo3DDocValuesField.encodePoint(p1.x, p1.y, p1.z, PlanetModel.SPHERE), xyzField.encodedValue)
        xyzField.setLocationValue(p2.x, p2.y, p2.z)
        assertEquals(Geo3DDocValuesField.encodePoint(p2.x, p2.y, p2.z, PlanetModel.SPHERE), xyzField.encodedValue)

        assertFailsWith<IllegalArgumentException> {
            xyzField.setLocationValue(10.0, 0.0, 0.0)
        }
    }

    @Test
    fun serializableObjectClassAndHomogeneousHeterogeneousArraysRoundTrip() {
        val pm = PlanetModel.WGS84
        val ptA = GeoPoint(pm, 0.25, -0.45)
        val ptB = GeoPoint(pm, -0.15, 0.85)

        // writeClass (instance, KClass, and Lucene class name / custom name)
        val outClassByInstance = ByteArrayDataOutput()
        SerializableObject.writeClass(outClassByInstance, ptA)
        val outClassByKClass = ByteArrayDataOutput()
        SerializableObject.writeClass(outClassByKClass, GeoPoint::class)
        val outClassByName = ByteArrayDataOutput()
        SerializableObject.writeClass(outClassByName, "org.apache.lucene.spatial3d.geom.GeoPoint")
        assertContentEquals(outClassByInstance.toByteArray(), outClassByKClass.toByteArray())
        assertContentEquals(outClassByInstance.toByteArray(), outClassByName.toByteArray())

        // Unregistered custom KClass rejects; custom class name encodes (false + utf8 name)
        val customObj = object : SerializableObject {
            override fun write(output: com.oddlyclever.kucene.store.DataOutput) {}
        }
        assertFailsWith<IllegalArgumentException> {
            SerializableObject.writeClass(ByteArrayDataOutput(), customObj)
        }
        val customOut = ByteArrayDataOutput()
        SerializableObject.writeClass(customOut, "com.example.CustomGeoShape")
        val customIn = ByteArrayDataInput(customOut.toByteArray())
        assertFalse(SerializableObject.readBoolean(customIn))
        assertEquals("com.example.CustomGeoShape", SerializableObject.readString(customIn))

        // Homogeneous array round-trip (array, list, KClass, reified, and null/empty)
        val homOut = ByteArrayDataOutput()
        SerializableObject.writeHomogeneousArray(homOut, arrayOf(ptA, ptB))
        val homBytes = homOut.toByteArray()
        assertContentEquals(listOf(ptA, ptB), SerializableObject.readHomogeneousArray(pm, ByteArrayDataInput(homBytes), GeoPoint::class))
        assertContentEquals(arrayOf(ptA, ptB), SerializableObject.readHomogeneousArray<GeoPoint>(pm, ByteArrayDataInput(homBytes)))

        val homListOut = ByteArrayDataOutput()
        SerializableObject.writeHomogeneousArray(homListOut, listOf(ptA, ptB))
        assertContentEquals(homBytes, homListOut.toByteArray())

        val emptyOut = ByteArrayDataOutput()
        SerializableObject.writeHomogeneousArray(emptyOut, null as List<GeoPoint>?)
        assertEquals(emptyList(), SerializableObject.readHomogeneousArray(pm, ByteArrayDataInput(emptyOut.toByteArray()), GeoPoint::class))

        // Heterogeneous array round-trip & type enforcement
        val circle = GeoCircleFactory.makeGeoCircle(pm, 0.2, -0.3, 0.1)
        val rect = GeoBBoxFactory.makeGeoBBox(pm, 0.4, 0.1, -0.3, 0.5)
        val hetOut = ByteArrayDataOutput()
        SerializableObject.writeHeterogeneousArray(hetOut, listOf(circle, rect))
        val hetBytes = hetOut.toByteArray()

        val readShapes: Array<GeoShape> = SerializableObject.readHeterogeneousArray(pm, ByteArrayDataInput(hetBytes))
        assertContentEquals(arrayOf<GeoShape>(circle, rect), readShapes)

        assertFailsWith<IllegalArgumentException> {
            SerializableObject.readHeterogeneousArray(pm, ByteArrayDataInput(hetBytes), GeoPolygon::class)
        }
    }

    @Test
    fun geoCompositePolygonExposesOutsideDistanceRelationshipAndIntersects() {
        val pm = PlanetModel.WGS84
        val poly1 = GeoPolygonFactory.makeGeoConvexPolygon(
            pm,
            listOf(
                GeoPoint(pm, 0.0, 0.0),
                GeoPoint(pm, 0.0, 0.2),
                GeoPoint(pm, 0.2, 0.2),
                GeoPoint(pm, 0.2, 0.0),
            ),
        )
        val poly2 = GeoPolygonFactory.makeGeoConvexPolygon(
            pm,
            listOf(
                GeoPoint(pm, 0.4, 0.4),
                GeoPoint(pm, 0.4, 0.6),
                GeoPoint(pm, 0.6, 0.6),
                GeoPoint(pm, 0.6, 0.4),
            ),
        )
        val composite = GeoCompositePolygon(pm).apply {
            addShape(poly1)
            addShape(poly2)
        }

        val insidePt = GeoPoint(pm, 0.1, 0.1)
        val outsidePt = GeoPoint(pm, -0.2, -0.2)
        assertEquals(0.0, composite.computeOutsideDistance(DistanceStyle.ARC, insidePt))
        assertTrue(composite.computeOutsideDistance(DistanceStyle.ARC, outsidePt) > 0.0)

        val overlapBox = GeoBBoxFactory.makeGeoBBox(pm, 0.25, 0.05, 0.05, 0.25)
        assertTrue(composite.intersects(overlapBox))
        val relationship = composite.getRelationship(overlapBox)
        assertTrue(relationship == GeoArea.OVERLAPS || relationship == GeoArea.CONTAINS || relationship == GeoArea.WITHIN)
    }
}
