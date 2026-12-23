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
import com.oddlyclever.kucene.spatial3d.geom.GeoAreaFactory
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.apache.lucene.spatial3d.Geo3DDocValuesField as JGeo3DDocValuesField
import org.apache.lucene.spatial3d.geom.DistanceStyle as JDistanceStyle
import org.apache.lucene.spatial3d.geom.GeoAreaFactory as JGeoAreaFactory
import org.apache.lucene.spatial3d.geom.GeoBBoxFactory as JGeoBBoxFactory
import org.apache.lucene.spatial3d.geom.GeoCircleFactory as JGeoCircleFactory
import org.apache.lucene.spatial3d.geom.GeoCompositePolygon as JGeoCompositePolygon
import org.apache.lucene.spatial3d.geom.GeoPoint as JGeoPoint
import org.apache.lucene.spatial3d.geom.GeoPolygon as JGeoPolygon
import org.apache.lucene.spatial3d.geom.GeoPolygonFactory as JGeoPolygonFactory
import org.apache.lucene.spatial3d.geom.GeoShape as JGeoShape
import org.apache.lucene.spatial3d.geom.PlanetModel as JPlanetModel
import org.apache.lucene.spatial3d.geom.SerializableObject as JSerializableObject

class LuceneSpatial3DGapParityTest {
    @Test
    fun geo3DDocValuesFieldSetLocationValueAndToStringMatchLucene106() {
        for ((km, jm) in listOf(PlanetModel.WGS84 to JPlanetModel.WGS84, PlanetModel.SPHERE to JPlanetModel.SPHERE)) {
            val kp1 = GeoPoint(km, 0.35, -1.1)
            val jp1 = JGeoPoint(jm, 0.35, -1.1)
            val kField = Geo3DDocValuesField("loc", kp1, km)
            val jField = JGeo3DDocValuesField("loc", jp1, jm)
            assertEquals(jField.numericValue().toLong(), kField.encodedValue)
            assertEquals(jField.toString(), kField.toString())

            val kp2 = GeoPoint(km, -0.45, 0.72)
            val jp2 = JGeoPoint(jm, -0.45, 0.72)
            kField.setLocationValue(kp2)
            jField.setLocationValue(jp2)
            assertEquals(jField.numericValue().toLong(), kField.encodedValue)
            assertEquals(jField.toString(), kField.toString())

            kField.setLocationValue(kp1.x, kp1.y, kp1.z)
            jField.setLocationValue(jp1.x, jp1.y, jp1.z)
            assertEquals(jField.numericValue().toLong(), kField.encodedValue)
            assertEquals(jField.toString(), kField.toString())
        }
    }

    @Test
    fun serializableObjectWriteClassAndArrayHelpersTwoWayWireParityWithLucene106() {
        val km = PlanetModel.WGS84
        val jm = JPlanetModel.WGS84

        // writeClass two-way byte parity
        val kPoints = listOf(GeoPoint(km, 0.1, 0.2), GeoPoint(km, -0.4, 1.3))
        val jPoints = listOf(JGeoPoint(jm, 0.1, 0.2), JGeoPoint(jm, -0.4, 1.3))

        val kClassOut = ByteArrayDataOutput()
        SerializableObject.writeClass(kClassOut, GeoPoint::class)
        val jClassOut = ByteArrayOutputStream()
        JSerializableObject.writeClass(jClassOut, JGeoPoint::class.java)
        assertContentEquals(jClassOut.toByteArray(), kClassOut.toByteArray())

        // Homogeneous array: writeHomogeneousArray / readHomogeneousArray two-way wire parity
        val kHomOut = ByteArrayDataOutput()
        SerializableObject.writeHomogeneousArray(kHomOut, kPoints)
        val kHomBytes = kHomOut.toByteArray()

        val jHomOut = ByteArrayOutputStream()
        JSerializableObject.writeHomogeneousArray(jHomOut, jPoints)
        val jHomBytes = jHomOut.toByteArray()

        assertContentEquals(jHomBytes, kHomBytes)
        assertContentEquals(
            kPoints,
            SerializableObject.readHomogeneousArray(km, ByteArrayDataInput(jHomBytes), GeoPoint::class),
        )
        assertContentEquals(
            jPoints.toTypedArray(),
            JSerializableObject.readHomogeneousArray(jm, ByteArrayInputStream(kHomBytes), JGeoPoint::class.java),
        )

        // Heterogeneous array: writeHeterogeneousArray / readHeterogeneousArray two-way wire parity
        val kPoly1 = GeoPolygonFactory.makeGeoConvexPolygon(
            km,
            listOf(GeoPoint(km, 0.0, 0.0), GeoPoint(km, 0.0, 0.2), GeoPoint(km, 0.2, 0.2), GeoPoint(km, 0.2, 0.0)),
        )
        val jPoly1 = JGeoPolygonFactory.makeGeoConvexPolygon(
            jm,
            listOf(JGeoPoint(jm, 0.0, 0.0), JGeoPoint(jm, 0.0, 0.2), JGeoPoint(jm, 0.2, 0.2), JGeoPoint(jm, 0.2, 0.0)),
        )
        val kCircle = GeoCircleFactory.makeGeoCircle(km, -0.2, 0.4, 0.1)
        val jCircle = JGeoCircleFactory.makeGeoCircle(jm, -0.2, 0.4, 0.1)

        val kHetOut = ByteArrayDataOutput()
        SerializableObject.writeHeterogeneousArray(kHetOut, listOf(kPoly1, kCircle))
        val kHetBytes = kHetOut.toByteArray()

        val jHetOut = ByteArrayOutputStream()
        JSerializableObject.writeHeterogeneousArray(jHetOut, listOf(jPoly1, jCircle))
        val jHetBytes = jHetOut.toByteArray()

        assertContentEquals(jHetBytes, kHetBytes)
        val kRead = SerializableObject.readHeterogeneousArray<GeoShape>(km, ByteArrayDataInput(jHetBytes))
        assertEquals(2, kRead.size)
        val jRead = JSerializableObject.readHeterogeneousArray(jm, ByteArrayInputStream(kHetBytes), JGeoShape::class.java)
        assertEquals(2, jRead.size)
        assertEquals(jPoly1, jRead[0] as JGeoPolygon)
        assertEquals(jCircle, jRead[1])
    }

    @Test
    fun geoCompositePolygonOutsideDistanceRelationshipAndIntersectsMatchLucene106() {
        val km = PlanetModel.WGS84
        val jm = JPlanetModel.WGS84

        val kComposite = GeoCompositePolygon(km).apply {
            addShape(
                GeoPolygonFactory.makeGeoConvexPolygon(
                    km,
                    listOf(GeoPoint(km, 0.0, 0.0), GeoPoint(km, 0.0, 0.2), GeoPoint(km, 0.2, 0.2), GeoPoint(km, 0.2, 0.0)),
                ),
            )
            addShape(
                GeoPolygonFactory.makeGeoConvexPolygon(
                    km,
                    listOf(GeoPoint(km, 0.3, 0.3), GeoPoint(km, 0.3, 0.5), GeoPoint(km, 0.5, 0.5), GeoPoint(km, 0.5, 0.3)),
                ),
            )
        }
        val jComposite = JGeoCompositePolygon(jm).apply {
            addShape(
                JGeoPolygonFactory.makeGeoConvexPolygon(
                    jm,
                    listOf(JGeoPoint(jm, 0.0, 0.0), JGeoPoint(jm, 0.0, 0.2), JGeoPoint(jm, 0.2, 0.2), JGeoPoint(jm, 0.2, 0.0)),
                ),
            )
            addShape(
                JGeoPolygonFactory.makeGeoConvexPolygon(
                    jm,
                    listOf(JGeoPoint(jm, 0.3, 0.3), JGeoPoint(jm, 0.3, 0.5), JGeoPoint(jm, 0.5, 0.5), JGeoPoint(jm, 0.5, 0.3)),
                ),
            )
        }

        for ((lat, lon) in listOf(0.1 to 0.1, -0.3 to -0.2, 0.25 to 0.25, 0.4 to 0.4)) {
            assertEquals(
                jComposite.computeOutsideDistance(JDistanceStyle.ARC, JGeoPoint(jm, lat, lon)),
                kComposite.computeOutsideDistance(DistanceStyle.ARC, GeoPoint(km, lat, lon)),
                1e-12,
            )
        }

        val kBoxes = listOf(
            GeoBBoxFactory.makeGeoBBox(km, 0.15, 0.05, 0.05, 0.15) to JGeoBBoxFactory.makeGeoBBox(jm, 0.15, 0.05, 0.05, 0.15),
            GeoBBoxFactory.makeGeoBBox(km, 0.25, -0.1, -0.1, 0.25) to JGeoBBoxFactory.makeGeoBBox(jm, 0.25, -0.1, -0.1, 0.25),
            GeoBBoxFactory.makeGeoBBox(km, -0.3, -0.5, -0.5, -0.3) to JGeoBBoxFactory.makeGeoBBox(jm, -0.3, -0.5, -0.5, -0.3),
        )
        for ((kb, jb) in kBoxes) {
            assertEquals(jComposite.intersects(jb), kComposite.intersects(kb))
            assertEquals(jComposite.getRelationship(jb), kComposite.getRelationship(kb))
        }
    }

    @Test
    fun geoAreaFactoryMatchesLucene106() {
        for ((km, jm) in listOf(PlanetModel.WGS84 to JPlanetModel.WGS84, PlanetModel.SPHERE to JPlanetModel.SPHERE)) {
            val kLatLon = GeoAreaFactory.makeGeoArea(km, 0.4, -0.1, -0.3, 0.5)
            val jLatLon = JGeoAreaFactory.makeGeoArea(jm, 0.4, -0.1, -0.3, 0.5)
            val kXyz = GeoAreaFactory.makeGeoArea(km, 0.5, 1.0, -0.5, 0.5, -0.5, 0.5)
            val jXyz = JGeoAreaFactory.makeGeoArea(jm, 0.5, 1.0, -0.5, 0.5, -0.5, 0.5)
            val kShapes = listOf(
                GeoCircleFactory.makeGeoCircle(km, 0.1, 0.1, 0.2),
                GeoBBoxFactory.makeGeoBBox(km, 0.2, 0.0, -0.1, 0.2),
                GeoCircleFactory.makeGeoCircle(km, -0.8, 1.5, 0.1),
            )
            val jShapes = listOf(
                JGeoCircleFactory.makeGeoCircle(jm, 0.1, 0.1, 0.2),
                JGeoBBoxFactory.makeGeoBBox(jm, 0.2, 0.0, -0.1, 0.2),
                JGeoCircleFactory.makeGeoCircle(jm, -0.8, 1.5, 0.1),
            )
            for ((ks, js) in kShapes.zip(jShapes)) {
                assertEquals(jLatLon.getRelationship(js), kLatLon.getRelationship(ks))
                assertEquals(jXyz.getRelationship(js), kXyz.getRelationship(ks))
            }
        }
    }
}
