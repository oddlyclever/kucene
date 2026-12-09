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

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Polygon
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.compat.lucene10.IndexableField
import com.oddlyclever.kucene.compat.lucene10.Lucene10Document
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexReader
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexWriter
import com.oddlyclever.kucene.compat.lucene10.Term
import com.oddlyclever.kucene.compat.lucene10.asStoreReader
import com.oddlyclever.kucene.spatial3d.geom.GeoPoint
import com.oddlyclever.kucene.spatial3d.geom.PlanetModel
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.document.Document as JDocument
import org.apache.lucene.document.Field as JField
import org.apache.lucene.document.StringField as JStringField
import org.apache.lucene.geo.Polygon as JPolygon
import org.apache.lucene.index.CheckIndex as JCheckIndex
import org.apache.lucene.index.DirectoryReader as JDirectoryReader
import org.apache.lucene.index.IndexWriter as JIndexWriter
import org.apache.lucene.index.IndexWriterConfig as JIndexWriterConfig
import org.apache.lucene.index.Term as JTerm
import org.apache.lucene.search.IndexSearcher as JIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as JMatchAllDocsQuery
import org.apache.lucene.search.Query as JQuery
import org.apache.lucene.search.Sort as JSort
import org.apache.lucene.search.SortField as JSortField
import org.apache.lucene.spatial3d.Geo3DDocValuesField as JGeo3DDocValuesField
import org.apache.lucene.spatial3d.Geo3DPoint as JGeo3DPoint
import org.apache.lucene.spatial3d.geom.GeoPoint as JGeoPoint
import org.apache.lucene.spatial3d.geom.PlanetModel as JPlanetModel
import org.apache.lucene.store.ByteBuffersDirectory as JByteBuffersDirectory
import org.apache.lucene.store.IOContext as JIOContext

class LuceneGeo3DOnDiskCompatibilityTest {
    private val models = listOf(
        PlanetModel.SPHERE to JPlanetModel.SPHERE,
        PlanetModel.WGS84 to JPlanetModel.WGS84,
    )

    private val docsSpec = listOf(
        "doc-0" to listOf(37.7749 to -122.4194),
        "doc-1" to listOf(37.8044 to -122.2712),
        "doc-2" to listOf(37.3382 to -121.8863),
        "doc-3" to listOf(38.1000 to -122.5000),
        "doc-multi" to listOf(-33.8688 to 151.2093, 37.7900 to -122.3900),
        "doc-del" to listOf(37.7755 to -122.4180),
        "doc-dl-e" to listOf(0.5 to 179.5),
        "doc-dl-w" to listOf(0.5 to -179.5),
        "doc-pole" to listOf(88.5 to 25.0),
        "doc-nodv" to listOf(40.7128 to -74.0060),
    )

    private fun copyToKucene(src: JByteBuffersDirectory): ByteArrayDirectory {
        val dst = ByteArrayDirectory()
        for (name in src.listAll()) {
            if (name == "write.lock") continue
            src.openInput(name, JIOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                dst.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return dst
    }

    private fun copyToLucene(src: ByteArrayDirectory): JByteBuffersDirectory {
        val dst = JByteBuffersDirectory()
        for (name in src.listAll()) {
            if (name == "write.lock") continue
            val bytes = src.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            dst.createOutput(name, JIOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return dst
    }

    private fun verifyQueriesAndSorts(
        km: PlanetModel,
        jm: JPlanetModel,
        kSearcher: IndexSearcher,
        kReader: Lucene10IndexReader,
        jSearcher: JIndexSearcher,
        jReader: JDirectoryReader,
    ) {
        val kStore = kReader.asStoreReader().storedFields()
        val jStored = jReader.storedFields()
        val scale = km.meanRadius / PlanetModel.WGS84.meanRadius

        fun assertQueryParity(kQuery: Query, jQuery: JQuery) {
            val kHits = kSearcher.search(kQuery, 100).scoreDocs
                .map { kStore.document(it.docId).get("id")!! }
                .toSet()
            val jHits = jSearcher.search(jQuery, 100).scoreDocs
                .map { jStored.document(it.doc).get("id")!! }
                .toSet()
            assertEquals(jHits, kHits)
        }

        fun assertSortParity(kSortField: SortField, jSortField: JSortField) {
            val kIds = kSearcher.search(
                MatchAllDocsQuery,
                100,
                Sort.of(kSortField, SortField.Doc()),
            ).scoreDocs.map { kStore.document(it.docId).get("id")!! }

            val jIds = jSearcher.search(
                JMatchAllDocsQuery.INSTANCE,
                100,
                JSort(jSortField, JSortField.FIELD_DOC),
            ).scoreDocs.map { jStored.document(it.doc).get("id")!! }

            assertEquals(jIds, kIds)
        }

        val outerLats = doubleArrayOf(37.2, 38.3, 38.3, 37.2, 37.2)
        val outerLons = doubleArrayOf(-122.6, -122.6, -121.8, -121.8, -122.6)
        val holeLats = doubleArrayOf(37.78, 37.78, 37.82, 37.82, 37.78)
        val holeLons = doubleArrayOf(-122.42, -122.25, -122.25, -122.42, -122.42)
        val kPoly = Polygon(outerLats, outerLons, listOf(Polygon(holeLats, holeLons)))
        val jPoly = JPolygon(outerLats, outerLons, JPolygon(holeLats, holeLons))

        val circleLats = DoubleArray(121)
        val circleLons = DoubleArray(121)
        for (i in 0..120) {
            val a = -2.0 * PI * (i % 120) / 120.0
            circleLats[i] = 37.78 + 0.3 * sin(a)
            circleLons[i] = -122.35 + 0.3 * cos(a)
        }
        val pathLats = doubleArrayOf(37.75, 37.82)
        val pathLons = doubleArrayOf(-122.45, -122.25)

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
        assertQueryParity(
            Geo3DPoint.newPolygonQuery("pt", km, kPoly),
            JGeo3DPoint.newPolygonQuery("pt", jm, jPoly),
        )
        assertQueryParity(
            Geo3DPoint.newLargePolygonQuery("pt", km, Polygon(circleLats, circleLons)),
            JGeo3DPoint.newLargePolygonQuery("pt", jm, JPolygon(circleLats, circleLons)),
        )
        assertQueryParity(
            Geo3DPoint.newPathQuery("pt", pathLats, pathLons, 10_000.0 * scale, km),
            JGeo3DPoint.newPathQuery("pt", pathLats, pathLons, 10_000.0 * scale, jm),
        )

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
    }

    @Test
    fun geo3DUtilDecodeFloorAndCeilInvariants() {
        for (pm in listOf(PlanetModel.SPHERE, PlanetModel.WGS84)) {
            assertEquals(-pm.MAX_VALUE, Geo3DUtil.decodeValueFloor(pm.MIN_ENCODED_VALUE, pm))
            assertEquals(pm.MAX_VALUE, Geo3DUtil.decodeValueCeil(pm.MAX_ENCODED_VALUE, pm))
            for (sampleLat in listOf(-89.9, -45.0, 0.0, 37.7749, 89.9)) {
                val p = GeoPoint(pm, Geo3DUtil.fromDegrees(sampleLat), Geo3DUtil.fromDegrees(-122.4))
                for (v in listOf(p.x, p.y, p.z)) {
                    val enc = pm.encodeValue(v)
                    val floor = Geo3DUtil.decodeValueFloor(enc, pm)
                    val ceil = Geo3DUtil.decodeValueCeil(enc, pm)
                    assertTrue(floor <= v + 1e-15, "floor=$floor > v=$v")
                    assertTrue(ceil >= v - 1e-15, "ceil=$ceil < v=$v")
                    assertTrue(floor <= ceil)
                }
            }
        }
    }

    @Test
    fun luceneWrittenGeo3DIndexReadByKucene() {
        for ((km, jm) in models) {
            val luceneDir = JByteBuffersDirectory()
            JIndexWriter(luceneDir, JIndexWriterConfig()).use { w ->
                for ((id, pts) in docsSpec) {
                    val doc = JDocument()
                    doc.add(JStringField("id", id, JField.Store.YES))
                    for ((lat, lon) in pts) {
                        doc.add(JGeo3DPoint("pt", jm, lat, lon))
                        if (id != "doc-nodv") {
                            val pt = JGeoPoint(jm, Math.toRadians(lat), Math.toRadians(lon))
                            doc.add(JGeo3DDocValuesField("dv", pt, jm))
                        }
                    }
                    w.addDocument(doc)
                }
                w.deleteDocuments(JTerm("id", "doc-del"))
                w.commit()
            }

            val kuceneDir = copyToKucene(luceneDir)
            JDirectoryReader.open(luceneDir).use { jr ->
                Lucene10IndexReader.open(kuceneDir).use { kr ->
                    verifyQueriesAndSorts(
                        km,
                        jm,
                        IndexSearcher(kr.asStoreReader()),
                        kr,
                        JIndexSearcher(jr),
                        jr,
                    )
                }
            }
            luceneDir.close()
        }
    }

    @Test
    fun kuceneWrittenGeo3DIndexReadByLucene() {
        for ((km, jm) in models) {
            val kuceneDir = ByteArrayDirectory()
            Lucene10IndexWriter(kuceneDir).use { w ->
                for ((id, pts) in docsSpec) {
                    val fields = ArrayList<IndexableField>()
                    fields.add(IndexableField.Indexed.keyword("id", id))
                    fields.add(IndexableField.Stored("id", StoredValue.Text(id)))
                    for ((lat, lon) in pts) {
                        fields.add(
                            IndexableField.Point(
                                "pt",
                                Geo3DPoint.packPoint(km, lat, lon),
                                Geo3DPoint.NUM_DIMS,
                                Geo3DPoint.BYTES_PER_DIM,
                            ),
                        )
                        if (id != "doc-nodv") {
                            fields.add(
                                IndexableField.DocValue.sortedNumeric(
                                    "dv",
                                    Geo3DDocValuesField.encodePoint(lat, lon, km),
                                ),
                            )
                        }
                    }
                    w.addDocument(Lucene10Document(fields))
                }
                w.deleteDocuments(Term("id", "doc-del"))
                w.commit()
            }

            val luceneDir = copyToLucene(kuceneDir)
            assertTrue(JCheckIndex(luceneDir).use { it.checkIndex() }.clean)
            JDirectoryReader.open(luceneDir).use { jr ->
                Lucene10IndexReader.open(kuceneDir).use { kr ->
                    verifyQueriesAndSorts(
                        km,
                        jm,
                        IndexSearcher(kr.asStoreReader()),
                        kr,
                        JIndexSearcher(jr),
                        jr,
                    )
                }
            }
            luceneDir.close()
        }
    }
}
