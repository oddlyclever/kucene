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
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Polygon
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.spatial3d.geom.PlanetModel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.apache.lucene.document.Document as JDocument
import org.apache.lucene.document.Field as JField
import org.apache.lucene.document.NumericDocValuesField as JNumericDocValuesField
import org.apache.lucene.document.StringField as JStringField
import org.apache.lucene.geo.Polygon as JPolygon
import org.apache.lucene.index.DirectoryReader as JDirectoryReader
import org.apache.lucene.index.IndexWriter as JIndexWriter
import org.apache.lucene.index.IndexWriterConfig as JIndexWriterConfig
import org.apache.lucene.search.IndexSearcher as JIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as JMatchAllDocsQuery
import org.apache.lucene.search.Query as JQuery
import org.apache.lucene.search.Sort as JSort
import org.apache.lucene.search.SortField as JSortField
import org.apache.lucene.spatial3d.Geo3DDocValuesField as JGeo3DDocValuesField
import org.apache.lucene.spatial3d.Geo3DPoint as JGeo3DPoint
import org.apache.lucene.spatial3d.geom.PlanetModel as JPlanetModel
import org.apache.lucene.store.ByteBuffersDirectory as JByteBuffersDirectory

class LuceneGeo3DPointAndSortParityTest {
    private val models = listOf(
        PlanetModel.SPHERE to JPlanetModel.SPHERE,
        PlanetModel.WGS84 to JPlanetModel.WGS84,
    )

    @Test
    fun pointEncodingQueriesAndSortsMatchLucene106() {
        val rng = Random(13901)
        val pointSamples = buildList {
            add(0.0 to 0.0)
            add(37.7749 to -122.4194)
            add(37.8044 to -122.2712)
            add(-33.8688 to 151.2093)
            add(51.5072 to -0.1276)
            add(89.5 to 179.5)
            add(-89.5 to -179.5)
            repeat(15) {
                add(rng.nextDouble(-85.0, 85.0) to rng.nextDouble(-180.0, 180.0))
            }
        }

        for ((km, jm) in models) {
            val scale = km.meanRadius / PlanetModel.WGS84.meanRadius
            // Byte-level and long-level encoding parity
            for ((lat, lon) in pointSamples) {
                val kBytes = Geo3DPoint.packPoint(km, lat, lon)
                val jPoint = JGeo3DPoint("pt", jm, lat, lon)
                val jBytes = jPoint.binaryValue().bytes
                assertContentEquals(jBytes, kBytes)

                val jpGeom = org.apache.lucene.spatial3d.geom.GeoPoint(jm, Math.toRadians(lat), Math.toRadians(lon))
                val kDv = Geo3DDocValuesField.encodePoint(lat, lon, km)
                val jDv = JGeo3DDocValuesField("dv", jpGeom, jm).numericValue().toLong()
                assertEquals(jDv, kDv)
            }

            // Build paired indexes
            val kIndex = InMemoryIndex()
            val dir = JByteBuffersDirectory()
            val writer = JIndexWriter(dir, JIndexWriterConfig())

            val docsSpec = listOf(
                // single-valued docs around cluster & global
                listOf(37.7749 to -122.4194),
                listOf(37.8044 to -122.2712),
                listOf(37.3382 to -121.8863),
                listOf(38.1000 to -122.5000),
                // multi-valued doc (one far, one near)
                listOf(-33.8688 to 151.2093, 37.7900 to -122.3900),
                // antimeridian docs
                listOf(0.5 to 179.5),
                listOf(0.5 to -179.5),
                // polar doc
                listOf(88.5 to 25.0),
                // doc with point only (missing doc values)
                listOf(40.7128 to -74.0060),
            )

            docsSpec.forEachIndexed { idx, pts ->
                val docIdStr = "doc-$idx"
                val kFields = buildList {
                    add(StringField("id", docIdStr))
                    for ((lat, lon) in pts) {
                        add(Geo3DPoint.field("pt", lat, lon, km))
                        if (idx != docsSpec.lastIndex) {
                            add(Geo3DDocValuesField.fromLatLon("dv", lat, lon, km))
                        }
                    }
                }
                kIndex.addDocument(Document(kFields))

                val jDoc = JDocument()
                jDoc.add(JStringField("id", docIdStr, JField.Store.YES))
                jDoc.add(JNumericDocValuesField("ord", idx.toLong()))
                for ((lat, lon) in pts) {
                    jDoc.add(JGeo3DPoint("pt", jm, lat, lon))
                    if (idx != docsSpec.lastIndex) {
                        val pt = org.apache.lucene.spatial3d.geom.GeoPoint(jm, Math.toRadians(lat), Math.toRadians(lon))
                        jDoc.add(JGeo3DDocValuesField("dv", pt, jm))
                    }
                }
                writer.addDocument(jDoc)
            }
            writer.commit()
            writer.close()

            val jReader = JDirectoryReader.open(dir)
            val jSearcher = JIndexSearcher(jReader)
            val jStored = jReader.storedFields()

            fun assertQueryParity(kQuery: Query, jQuery: JQuery) {
                val kHits = kIndex.search(kQuery, 100).scoreDocs
                    .map { kIndex.document(it.docId).get("id")!! }
                    .toSet()
                val jHits = jSearcher.search(jQuery, 100).scoreDocs
                    .map { jStored.document(it.doc).get("id")!! }
                    .toSet()
                assertEquals(jHits, kHits)
            }

            // Distance, Box, Dateline Box, Polygon (with hole), Large Polygon, Path queries
            assertQueryParity(
                Geo3DPoint.newDistanceQuery("pt", km, 37.7749, -122.4194, 50_000.0 * scale),
                JGeo3DPoint.newDistanceQuery("pt", jm, 37.7749, -122.4194, 50_000.0 * scale),
            )
            assertQueryParity(
                Geo3DPoint.newBoxQuery("pt", km, 37.2, 38.2, -122.6, -121.8),
                JGeo3DPoint.newBoxQuery("pt", jm, 37.2, 38.2, -122.6, -121.8),
            )
            assertQueryParity(
                Geo3DPoint.newBoxQuery("pt", km, -5.0, 5.0, 175.0, -175.0),
                JGeo3DPoint.newBoxQuery("pt", jm, -5.0, 5.0, 175.0, -175.0),
            )

            // Outer clockwise, hole counter-clockwise (Geo3DPoint.newPolygonQuery contract)
            val outerLats = doubleArrayOf(37.2, 38.3, 38.3, 37.2, 37.2)
            val outerLons = doubleArrayOf(-122.6, -122.6, -121.8, -121.8, -122.6)
            val holeLats = doubleArrayOf(37.78, 37.78, 37.82, 37.82, 37.78)
            val holeLons = doubleArrayOf(-122.42, -122.25, -122.25, -122.42, -122.42)
            val kPoly = Polygon(outerLats, outerLons, listOf(Polygon(holeLats, holeLons)))
            val jPoly = JPolygon(outerLats, outerLons, JPolygon(holeLats, holeLons))
            assertQueryParity(
                Geo3DPoint.newPolygonQuery("pt", km, kPoly),
                JGeo3DPoint.newPolygonQuery("pt", jm, jPoly),
            )

            val circleLats = DoubleArray(121)
            val circleLons = DoubleArray(121)
            for (i in 0..120) {
                val a = -2.0 * PI * (i % 120) / 120.0
                circleLats[i] = 37.78 + 0.3 * sin(a)
                circleLons[i] = -122.35 + 0.3 * cos(a)
            }
            circleLats[120] = circleLats[0]
            circleLons[120] = circleLons[0]
            assertQueryParity(
                Geo3DPoint.newLargePolygonQuery("pt", km, Polygon(circleLats, circleLons)),
                JGeo3DPoint.newLargePolygonQuery("pt", jm, JPolygon(circleLats, circleLons)),
            )

            val pathLats = doubleArrayOf(37.75, 37.82)
            val pathLons = doubleArrayOf(-122.45, -122.25)
            assertQueryParity(
                Geo3DPoint.newPathQuery("pt", pathLats, pathLons, 10_000.0 * scale, km),
                JGeo3DPoint.newPathQuery("pt", pathLats, pathLons, 10_000.0 * scale, jm),
            )

            fun assertSortParity(kSortField: SortField, jSortField: JSortField) {
                val kIds = kIndex.search(
                    MatchAllDocsQuery,
                    100,
                    Sort.of(kSortField, SortField.Doc()),
                ).scoreDocs.map { kIndex.document(it.docId).get("id")!! }

                val jIds = jSearcher.search(
                    JMatchAllDocsQuery(),
                    100,
                    JSort(jSortField, JSortField.FIELD_DOC),
                ).scoreDocs.map { jStored.document(it.doc).get("id")!! }

                assertEquals(jIds, kIds)
            }

            assertSortParity(
                Geo3DDocValuesField.newDistanceSort("dv", 37.7749, -122.4194, 150_000.0 * scale, km),
                JGeo3DDocValuesField.newDistanceSort("dv", 37.7749, -122.4194, 150_000.0 * scale, jm),
            )
            assertSortParity(
                Geo3DDocValuesField.newPathSort("dv", pathLats, pathLons, 100_000.0 * scale, km),
                JGeo3DDocValuesField.newPathSort("dv", pathLats, pathLons, 100_000.0 * scale, jm),
            )
            assertSortParity(
                Geo3DDocValuesField.newOutsideDistanceSort("dv", 37.7749, -122.4194, 5_000.0 * scale, km),
                JGeo3DDocValuesField.newOutsideDistanceSort("dv", 37.7749, -122.4194, 5_000.0 * scale, jm),
            )
            assertSortParity(
                Geo3DDocValuesField.newOutsideBoxSort("dv", 37.75, 37.80, -122.43, -122.38, km),
                JGeo3DDocValuesField.newOutsideBoxSort("dv", 37.75, 37.80, -122.43, -122.38, jm),
            )
            assertSortParity(
                Geo3DDocValuesField.newOutsidePolygonSort("dv", km, kPoly),
                JGeo3DDocValuesField.newOutsidePolygonSort("dv", jm, jPoly),
            )
            assertSortParity(
                Geo3DDocValuesField.newOutsideLargePolygonSort("dv", km, Polygon(circleLats, circleLons)),
                JGeo3DDocValuesField.newOutsideLargePolygonSort("dv", jm, JPolygon(circleLats, circleLons)),
            )
            assertSortParity(
                Geo3DDocValuesField.newOutsidePathSort("dv", pathLats, pathLons, 5_000.0 * scale, km),
                JGeo3DDocValuesField.newOutsidePathSort("dv", pathLats, pathLons, 5_000.0 * scale, jm),
            )

            jReader.close()
            dir.close()
        }
    }
}
