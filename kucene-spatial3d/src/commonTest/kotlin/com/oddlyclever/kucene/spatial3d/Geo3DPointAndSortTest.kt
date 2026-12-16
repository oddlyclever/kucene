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

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Polygon
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.spatial3d.geom.GeoCircleFactory
import com.oddlyclever.kucene.spatial3d.geom.GeoPoint
import com.oddlyclever.kucene.spatial3d.geom.PlanetModel
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Geo3DPointAndSortTest {
    @Test
    fun encodingDecodingAndQueriesAndSortsWorkAcrossPlanetModels() {
        for (pm in listOf(PlanetModel.SPHERE, PlanetModel.WGS84)) {
            val scale = pm.meanRadius / PlanetModel.WGS84.meanRadius
            val bytes = Geo3DPoint.packPoint(pm, 37.7749, -122.4194)
            assertEquals(12, bytes.size)
            val dx = Geo3DPoint.decodeDimension(bytes, 0, pm)
            val dy = Geo3DPoint.decodeDimension(bytes, 4, pm)
            val dz = Geo3DPoint.decodeDimension(bytes, 8, pm)
            val expectedPt = GeoPoint(pm, Geo3DUtil.fromDegrees(37.7749), Geo3DUtil.fromDegrees(-122.4194))
            assertTrue(abs(dx - expectedPt.x) < 1e-6)
            assertTrue(abs(dy - expectedPt.y) < 1e-6)
            assertTrue(abs(dz - expectedPt.z) < 1e-6)

            val idx = InMemoryIndex()
            // doc 0: SF
            idx.addDocument(
                Document.of(
                    StringField("id", "sf"),
                    Geo3DPoint.field("pt", 37.7749, -122.4194, pm),
                    Geo3DDocValuesField.fromLatLon("dv", 37.7749, -122.4194, pm),
                ),
            )
            // doc 1: Oakland (~13 km from SF)
            idx.addDocument(
                Document.of(
                    StringField("id", "oak"),
                    Geo3DPoint.field("pt", 37.8044, -122.2712, pm),
                    Geo3DDocValuesField.fromLatLon("dv", 37.8044, -122.2712, pm),
                ),
            )
            // doc 2: Multi-valued (Tokyo far + San Jose ~67 km)
            idx.addDocument(
                Document.of(
                    StringField("id", "multi"),
                    Geo3DPoint.field("pt", 35.6762, 139.6503, pm),
                    Geo3DPoint.field("pt", 37.3382, -121.8863, pm),
                    Geo3DDocValuesField.fromLatLon("dv", 35.6762, 139.6503, pm),
                    Geo3DDocValuesField.fromLatLon("dv", 37.3382, -121.8863, pm),
                ),
            )
            // doc 3: London, missing doc-values field
            idx.addDocument(
                Document.of(
                    StringField("id", "lon"),
                    Geo3DPoint.field("pt", 51.5072, -0.1276, pm),
                ),
            )

            val distHits = idx.search(Geo3DPoint.newDistanceQuery("pt", pm, 37.7749, -122.4194, 25_000.0 * scale), 10)
            assertEquals(setOf("sf", "oak"), distHits.scoreDocs.map { idx.document(it.docId).get("id") }.toSet())

            val bayHits = idx.search(Geo3DPoint.newDistanceQuery("pt", pm, 37.7749, -122.4194, 100_000.0 * scale), 10)
            assertEquals(
                setOf("sf", "oak", "multi"),
                bayHits.scoreDocs.map { idx.document(it.docId).get("id") }.toSet(),
            )
            assertEquals(3, bayHits.totalHits)

            val boxHits = idx.search(Geo3DPoint.newBoxQuery("pt", pm, 37.2, 37.9, -122.5, -121.8), 10)
            assertEquals(
                setOf("sf", "oak", "multi"),
                boxHits.scoreDocs.map { idx.document(it.docId).get("id") }.toSet(),
            )

            val boxPoly = Polygon(
                doubleArrayOf(37.2, 37.9, 37.9, 37.2, 37.2),
                doubleArrayOf(-122.5, -122.5, -121.8, -121.8, -122.5),
            )
            val polyHits = idx.search(Geo3DPoint.newPolygonQuery("pt", pm, boxPoly), 10)
            assertEquals(
                setOf("sf", "oak", "multi"),
                polyHits.scoreDocs.map { idx.document(it.docId).get("id") }.toSet(),
            )

            // Large >100-edge clockwise polygon around SF/Oakland
            val lats = DoubleArray(121)
            val lons = DoubleArray(121)
            for (i in 0..120) {
                val a = -2.0 * PI * (i % 120) / 120.0
                lats[i] = 37.78 + 0.25 * sin(a)
                lons[i] = -122.35 + 0.25 * cos(a)
            }
            lats[120] = lats[0]
            lons[120] = lons[0]
            val largeHits = idx.search(Geo3DPoint.newLargePolygonQuery("pt", pm, Polygon(lats, lons)), 10)
            assertEquals(setOf("sf", "oak"), largeHits.scoreDocs.map { idx.document(it.docId).get("id") }.toSet())

            val pathHits = idx.search(
                Geo3DPoint.newPathQuery(
                    "pt",
                    doubleArrayOf(37.75, 37.82),
                    doubleArrayOf(-122.45, -122.25),
                    5_000.0 * scale,
                    pm,
                ),
                10,
            )
            assertEquals(setOf("sf", "oak"), pathHits.scoreDocs.map { idx.document(it.docId).get("id") }.toSet())

            val shapeHits = idx.search(
                Geo3DPoint.newShapeQuery(
                    "pt",
                    GeoCircleFactory.makeGeoCircle(
                        pm,
                        Geo3DUtil.fromDegrees(37.7749),
                        Geo3DUtil.fromDegrees(-122.4194),
                        0.005,
                    ),
                ),
                10,
            )
            assertEquals(setOf("sf", "oak"), shapeHits.scoreDocs.map { idx.document(it.docId).get("id") }.toSet())

            // Distance sort (sf -> oak -> multi, missing last; outside-circle multi drops outside vs oak/sf)
            val distSort = idx.search(
                MatchAllDocsQuery,
                10,
                Sort.of(
                    Geo3DDocValuesField.newDistanceSort("dv", 37.7749, -122.4194, 150_000.0 * scale, pm),
                    SortField.Doc(),
                ),
            )
            assertEquals(listOf("sf", "oak", "multi", "lon"), distSort.scoreDocs.map { idx.document(it.docId).get("id") })

            val outsideBoxSort = idx.search(
                MatchAllDocsQuery,
                10,
                Sort.of(
                    Geo3DDocValuesField.newOutsideBoxSort("dv", 37.76, 37.79, -122.45, -122.40, pm),
                    SortField.Doc(),
                ),
            )
            assertEquals(listOf("sf", "oak", "multi", "lon"), outsideBoxSort.scoreDocs.map { idx.document(it.docId).get("id") })

            // Verify liveDocs filtering skips deleted docs
            val baseReader = idx.asReader()
            val leaf = baseReader.leaves().single().reader
            val maskedLeaf = object : LeafReader() {
                override val maxDoc: Int get() = leaf.maxDoc
                override val numDocs: Int get() = leaf.maxDoc - 1
                override val liveDocs: Bits = object : Bits {
                    override val length: Int get() = leaf.maxDoc
                    override fun get(index: Int): Boolean = index != 1
                }
                override val fieldInfos: FieldInfos get() = leaf.fieldInfos
                override fun terms(field: String): Terms? = leaf.terms(field)
                override fun norms(field: String): NumericDocValues? = leaf.norms(field)
                override fun storedFields(): StoredFields = leaf.storedFields()
                override fun sortedNumericDocValues(field: String): SortedNumericDocValues? =
                    leaf.sortedNumericDocValues(field)
                override fun visitPoints(field: String, visit: (Int, ByteArray) -> Unit): Boolean =
                    leaf.visitPoints(field, visit)
                override fun close() = leaf.close()
            }
            val maskedReader = object : IndexReader() {
                override fun leaves(): List<LeafReaderContext> = listOf(LeafReaderContext(maskedLeaf, 0, 0))
                override fun doClose() = baseReader.close()
            }
            val searcher = IndexSearcher(maskedReader)
            val liveHits = searcher.search(Geo3DPoint.newDistanceQuery("pt", pm, 37.7749, -122.4194, 25_000.0 * scale), 10)
            assertEquals(listOf("sf"), liveHits.scoreDocs.map { idx.document(it.docId).get("id") })
        }
    }
}
