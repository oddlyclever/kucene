package com.oddlyclever.kucene.spatial

import com.oddlyclever.kucene.Document as KuceneDocument
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Sort as KuceneSort
import com.oddlyclever.kucene.StringField as KuceneStringField
import com.oddlyclever.kucene.compat.lucene10.IndexWriter as KuceneWriter
import com.oddlyclever.kucene.compat.lucene10.IndexWriterConfig as KuceneWriterConfig
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexReader
import com.oddlyclever.kucene.compat.lucene10.asStoreReader
import com.oddlyclever.kucene.spatial.bbox.BBoxStrategy as KuceneBBoxStrategy
import com.oddlyclever.kucene.spatial.composite.CompositeSpatialStrategy as KuceneCompositeSpatialStrategy
import com.oddlyclever.kucene.spatial.prefix.HeatmapFacetCounter as KuceneHeatmapFacetCounter
import com.oddlyclever.kucene.spatial.prefix.NumberRangePrefixTreeStrategy as KuceneNRPTStrategy
import com.oddlyclever.kucene.spatial.prefix.PrefixTreeFacetCounter as KuceneFacetCounter
import com.oddlyclever.kucene.spatial.prefix.RecursivePrefixTreeStrategy as KuceneRPTStrategy
import com.oddlyclever.kucene.spatial.prefix.TermQueryPrefixTreeStrategy as KuceneTQStrategy
import com.oddlyclever.kucene.spatial.prefix.tree.Cell as KuceneCell
import com.oddlyclever.kucene.spatial.prefix.tree.DateLevel
import com.oddlyclever.kucene.spatial.prefix.tree.DateRangePrefixTree as KuceneDateRangePrefixTree
import com.oddlyclever.kucene.spatial.prefix.tree.GeohashPrefixTree as KuceneGeohashPrefixTree
import com.oddlyclever.kucene.spatial.prefix.tree.NumberRangePrefixTree as KuceneNRPT
import com.oddlyclever.kucene.spatial.prefix.tree.PackedQuadPrefixTree as KucenePackedQuadPrefixTree
import com.oddlyclever.kucene.spatial.prefix.tree.QuadPrefixTree as KuceneQuadPrefixTree
import com.oddlyclever.kucene.spatial.prefix.tree.SpatialPrefixTree as KuceneSpatialPrefixTree
import com.oddlyclever.kucene.spatial.prefix.tree.SpatialPrefixTreeFactory as KuceneSPTFactory
import com.oddlyclever.kucene.spatial.prefix.tree.UtcDateTime
import com.oddlyclever.kucene.spatial.prefix.tree.fromHexBytes
import com.oddlyclever.kucene.spatial.query.SpatialArgs as KuceneSpatialArgs
import com.oddlyclever.kucene.spatial.query.SpatialArgsParser as KuceneSpatialArgsParser
import com.oddlyclever.kucene.spatial.query.SpatialOperation as KuceneSpatialOperation
import com.oddlyclever.kucene.spatial.query.UnsupportedSpatialOperation as KuceneUnsupportedSpatialOperation
import com.oddlyclever.kucene.spatial.serialized.SerializedDVStrategy as KuceneSerializedDVStrategy
import com.oddlyclever.kucene.spatial.shape.SpatialContext as KuceneSpatialContext
import com.oddlyclever.kucene.spatial.shape.SpatialRelation as KuceneSpatialRelation
import com.oddlyclever.kucene.spatial.spatial4j.Geo3dShapeFactory as KuceneGeo3dShapeFactory
import com.oddlyclever.kucene.spatial.spatial4j.Geo3dSpatialContextFactory as KuceneGeo3dSpatialContextFactory
import com.oddlyclever.kucene.spatial.util.CachingDoubleValueSource as KuceneCachingDoubleValueSource
import com.oddlyclever.kucene.spatial.util.ShapeAreaValueSource as KuceneShapeAreaValueSource
import com.oddlyclever.kucene.spatial.vector.PointVectorStrategy as KucenePointVectorStrategy
import com.oddlyclever.kucene.spatial3d.geom.PlanetModel as KucenePlanetModel
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.index.DirectoryReader as LuceneDirectoryReader
import org.apache.lucene.index.IndexWriter as LuceneIndexWriter
import org.apache.lucene.index.IndexWriterConfig as LuceneIndexWriterConfig
import org.apache.lucene.index.MultiTerms
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.spatial.bbox.BBoxStrategy as LuceneBBoxStrategy
import org.apache.lucene.spatial.composite.CompositeSpatialStrategy as LuceneCompositeSpatialStrategy
import org.apache.lucene.spatial.prefix.HeatmapFacetCounter as LuceneHeatmapFacetCounter
import org.apache.lucene.spatial.prefix.NumberRangePrefixTreeStrategy as LuceneNRPTStrategy
import org.apache.lucene.spatial.prefix.PrefixTreeFacetCounter as LuceneFacetCounter
import org.apache.lucene.spatial.prefix.RecursivePrefixTreeStrategy as LuceneRPTStrategy
import org.apache.lucene.spatial.prefix.TermQueryPrefixTreeStrategy as LuceneTQStrategy
import org.apache.lucene.spatial.prefix.tree.Cell as LuceneCell
import org.apache.lucene.spatial.prefix.tree.DateRangePrefixTree as LuceneDateRangePrefixTree
import org.apache.lucene.spatial.prefix.tree.GeohashPrefixTree as LuceneGeohashPrefixTree
import org.apache.lucene.spatial.prefix.tree.NumberRangePrefixTree as LuceneNRPT
import org.apache.lucene.spatial.prefix.tree.PackedQuadPrefixTree as LucenePackedQuadPrefixTree
import org.apache.lucene.spatial.prefix.tree.QuadPrefixTree as LuceneQuadPrefixTree
import org.apache.lucene.spatial.prefix.tree.SpatialPrefixTree as LuceneSpatialPrefixTree
import org.apache.lucene.spatial.prefix.tree.SpatialPrefixTreeFactory as LuceneSPTFactory
import org.apache.lucene.spatial.query.SpatialArgs as LuceneSpatialArgs
import org.apache.lucene.spatial.query.SpatialArgsParser as LuceneSpatialArgsParser
import org.apache.lucene.spatial.query.SpatialOperation as LuceneSpatialOperation
import org.apache.lucene.spatial.query.UnsupportedSpatialOperation as LuceneUnsupportedSpatialOperation
import org.apache.lucene.spatial.serialized.SerializedDVStrategy as LuceneSerializedDVStrategy
import org.apache.lucene.spatial.spatial4j.Geo3dShapeFactory as LuceneGeo3dShapeFactory
import org.apache.lucene.spatial.spatial4j.Geo3dSpatialContextFactory as LuceneGeo3dSpatialContextFactory
import org.apache.lucene.spatial.util.CachingDoubleValueSource as LuceneCachingDoubleValueSource
import org.apache.lucene.spatial.util.ShapeAreaValueSource as LuceneShapeAreaValueSource
import org.apache.lucene.spatial.vector.PointVectorStrategy as LucenePointVectorStrategy
import org.apache.lucene.spatial3d.geom.PlanetModel as LucenePlanetModel
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import org.locationtech.spatial4j.context.SpatialContext as L4jSpatialContext
import org.locationtech.spatial4j.shape.SpatialRelation as L4jSpatialRelation
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LuceneSpatialExtrasParityTest {
    private val kCtx = KuceneSpatialContext.GEO
    private val lCtx = L4jSpatialContext.GEO

    private fun luceneSearchIds(
        searcher: LuceneIndexSearcher,
        query: org.apache.lucene.search.Query,
    ): Set<String> {
        val td = searcher.search(query, 50)
        val stored = searcher.storedFields()
        return td.scoreDocs.map { stored.document(it.doc).get("id") }.toSet()
    }

    private fun kuceneSearchIds(
        searcher: KuceneIndexSearcher,
        query: com.oddlyclever.kucene.Query,
    ): Set<String> {
        val td = searcher.search(query, 50)
        val stored = searcher.storedFields()
        return td.scoreDocs.map { stored.document(it.docId).get("id")!! }.toSet()
    }

    private fun readKuceneTerms(searcher: KuceneIndexSearcher, field: String): List<String> {
        val list = ArrayList<String>()
        for (leaf in searcher.getTopReaderContext().leaves()) {
            val te = leaf.reader.terms(field)?.iterator() ?: continue
            while (true) {
                val t = te.next() ?: break
                list.add(t)
            }
        }
        return list.sorted()
    }

    private fun readLuceneTermsBytes(reader: LuceneDirectoryReader, field: String): List<ByteArray> {
        val list = ArrayList<ByteArray>()
        val terms = MultiTerms.getTerms(reader, field) ?: return emptyList()
        val te = terms.iterator()
        while (true) {
            val br: BytesRef = te.next() ?: break
            list.add(BytesRef.deepCopyOf(br).bytes)
        }
        return list
    }

    @Test
    fun pointVectorStrategyDistanceAndReciprocalScoresMatchLucene10_6() {
        val kStrategy = KucenePointVectorStrategy.newInstance(kCtx, "pt")
        val lStrategy = LucenePointVectorStrategy.newInstance(lCtx, "pt")

        val sampleCoords = listOf(
            "nyc" to (-73.9857 to 40.7484),
            "boston" to (-71.0589 to 42.3601),
            "philly" to (-75.1652 to 39.9526),
            "london" to (-0.1276 to 51.5072),
            "tokyo" to (139.6917 to 35.6895),
            "sydney" to (151.2093 to -33.8688),
        )

        val kIndex = InMemoryIndex()
        val lDir = ByteBuffersDirectory()
        LuceneIndexWriter(lDir, LuceneIndexWriterConfig()).use { writer ->
            for ((id, xy) in sampleCoords) {
                val (x, y) = xy
                kIndex.addDocument(
                    KuceneDocument(
                        listOf(KuceneStringField("id", id, stored = true)) +
                            kStrategy.createIndexableFields(kCtx.getShapeFactory().pointXY(x, y)),
                    ),
                )
                writer.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        for (f in lStrategy.createIndexableFields(lCtx.getShapeFactory().pointXY(x, y))) add(f)
                    },
                )
            }
        }

        val kSearcher = KuceneIndexSearcher(kIndex.asReader())
        LuceneDirectoryReader.open(lDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)

            val kBox = kCtx.getShapeFactory().rect(-76.0, -70.0, 39.0, 43.0)
            val lBox = lCtx.getShapeFactory().rect(-76.0, -70.0, 39.0, 43.0)
            for ((kOp, lOp) in listOf(
                KuceneSpatialOperation.Intersects to LuceneSpatialOperation.Intersects,
                KuceneSpatialOperation.IsWithin to LuceneSpatialOperation.IsWithin,
            )) {
                assertEquals(
                    luceneSearchIds(lSearcher, lStrategy.makeQuery(LuceneSpatialArgs(lOp, lBox))),
                    kuceneSearchIds(kSearcher, kStrategy.makeQuery(KuceneSpatialArgs(kOp, kBox))),
                )
            }

            val kCircle = kCtx.getShapeFactory().circle(-73.9857, 40.7484, 3.5)
            val lCircle = lCtx.getShapeFactory().circle(-73.9857, 40.7484, 3.5)
            assertEquals(
                luceneSearchIds(lSearcher, lStrategy.makeQuery(LuceneSpatialArgs(LuceneSpatialOperation.Intersects, lCircle))),
                kuceneSearchIds(kSearcher, kStrategy.makeQuery(KuceneSpatialArgs(KuceneSpatialOperation.Intersects, kCircle))),
            )

            // Exact numeric distance values + reciprocal distance values parity
            val originK = kCtx.getShapeFactory().pointXY(-73.9857, 40.7484)
            val originL = lCtx.getShapeFactory().pointXY(-73.9857, 40.7484)
            val kDistSorted = kSearcher.searchFieldDocs(
                MatchAllDocsQuery,
                10,
                KuceneSort.of(kStrategy.makeDistanceValueSource(originK, 111.195).getSortField(false)),
            )
            val lDistSorted = lSearcher.search(
                LuceneMatchAllDocsQuery.INSTANCE,
                10,
                LuceneSort(lStrategy.makeDistanceValueSource(originL, 111.195).getSortField(false)),
            )
            assertEquals(lDistSorted.scoreDocs.size, kDistSorted.fieldDocs.size)
            for (i in lDistSorted.scoreDocs.indices) {
                val lFd = lDistSorted.scoreDocs[i] as org.apache.lucene.search.FieldDoc
                val kFd = kDistSorted.fieldDocs[i]
                assertEquals(
                    lSearcher.storedFields().document(lFd.doc).get("id"),
                    kSearcher.storedFields().document(kFd.docId).get("id"),
                )
                val lVal = (lFd.fields[0] as Number).toDouble()
                val kVal = (kFd.fields[0] as Number).toDouble()
                assertTrue(abs(lVal - kVal) < 1e-4, "Distance value mismatch: Lucene=$lVal vs Kucene=$kVal")
            }

            val kRecipSorted = kSearcher.searchFieldDocs(
                MatchAllDocsQuery,
                10,
                KuceneSort.of(kStrategy.makeRecipDistanceValueSource(kBox).getSortField(true)),
            )
            val lRecipSorted = lSearcher.search(
                LuceneMatchAllDocsQuery.INSTANCE,
                10,
                LuceneSort(lStrategy.makeRecipDistanceValueSource(lBox).getSortField(true)),
            )
            for (i in lRecipSorted.scoreDocs.indices) {
                val lFd = lRecipSorted.scoreDocs[i] as org.apache.lucene.search.FieldDoc
                val kFd = kRecipSorted.fieldDocs[i]
                val lVal = (lFd.fields[0] as Number).toDouble()
                val kVal = (kFd.fields[0] as Number).toDouble()
                assertTrue(abs(lVal - kVal) < 1e-4, "Reciprocal value mismatch: Lucene=$lVal vs Kucene=$kVal")
            }
        }
    }

    @Test
    fun bboxStrategyAllOperationsAndValuesMatchLucene10_6() {
        val kBBox = KuceneBBoxStrategy.newInstance(kCtx, "box")
        val lBBox = LuceneBBoxStrategy.newInstance(lCtx, "box")

        val boxes = mapOf(
            "a" to doubleArrayOf(-10.0, -2.0, -10.0, -2.0),
            "b" to doubleArrayOf(-5.0, 5.0, -5.0, 5.0),
            "exact" to doubleArrayOf(-6.0, 6.0, -6.0, 6.0),
            "c" to doubleArrayOf(-20.0, 20.0, -20.0, 20.0),
            "d" to doubleArrayOf(30.0, 40.0, 30.0, 40.0),
            "xdl" to doubleArrayOf(170.0, -170.0, -10.0, 10.0),
        )

        val kIndex = InMemoryIndex()
        val lDir = ByteBuffersDirectory()
        LuceneIndexWriter(lDir, LuceneIndexWriterConfig()).use { writer ->
            for ((id, b) in boxes) {
                kIndex.addDocument(
                    KuceneDocument(
                        listOf(KuceneStringField("id", id, stored = true)) +
                            kBBox.createIndexableFields(kCtx.getShapeFactory().rect(b[0], b[1], b[2], b[3])),
                    ),
                )
                writer.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        for (f in lBBox.createIndexableFields(lCtx.getShapeFactory().rect(b[0], b[1], b[2], b[3]))) {
                            add(f)
                        }
                    },
                )
            }
        }

        val kSearcher = KuceneIndexSearcher(kIndex.asReader())
        val qCoords = doubleArrayOf(-6.0, 6.0, -6.0, 6.0)
        val kQRect = kCtx.getShapeFactory().rect(qCoords[0], qCoords[1], qCoords[2], qCoords[3])
        val lQRect = lCtx.getShapeFactory().rect(qCoords[0], qCoords[1], qCoords[2], qCoords[3])

        val ops = listOf(
            KuceneSpatialOperation.Intersects to LuceneSpatialOperation.Intersects,
            KuceneSpatialOperation.IsWithin to LuceneSpatialOperation.IsWithin,
            KuceneSpatialOperation.Contains to LuceneSpatialOperation.Contains,
            KuceneSpatialOperation.IsDisjointTo to LuceneSpatialOperation.IsDisjointTo,
            KuceneSpatialOperation.IsEqualTo to LuceneSpatialOperation.IsEqualTo,
            KuceneSpatialOperation.BBoxIntersects to LuceneSpatialOperation.BBoxIntersects,
            KuceneSpatialOperation.BBoxWithin to LuceneSpatialOperation.BBoxWithin,
        )

        LuceneDirectoryReader.open(lDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)
            for ((kOp, lOp) in ops) {
                val kHits = kuceneSearchIds(kSearcher, kBBox.makeQuery(KuceneSpatialArgs(kOp, kQRect)))
                val lHits = luceneSearchIds(lSearcher, lBBox.makeQuery(LuceneSpatialArgs(lOp, lQRect)))
                assertEquals(lHits, kHits, "BBox operation mismatch for ${kOp.name}")
            }

            // Exact overlap ratio score parity
            val kSorted = kSearcher.searchFieldDocs(
                kBBox.makeQuery(KuceneSpatialArgs(KuceneSpatialOperation.Intersects, kQRect)),
                10,
                KuceneSort.of(kBBox.makeOverlapRatioValueSource(kQRect, 0.25).getSortField(true)),
            )
            val lSorted = lSearcher.search(
                lBBox.makeQuery(LuceneSpatialArgs(LuceneSpatialOperation.Intersects, lQRect)),
                10,
                LuceneSort(lBBox.makeOverlapRatioValueSource(lQRect, 0.25).getSortField(true)),
            )
            assertEquals(lSorted.scoreDocs.size, kSorted.fieldDocs.size)
            for (i in lSorted.scoreDocs.indices) {
                val lFd = lSorted.scoreDocs[i] as org.apache.lucene.search.FieldDoc
                val kFd = kSorted.fieldDocs[i]
                assertEquals(
                    lSearcher.storedFields().document(lFd.doc).get("id"),
                    kSearcher.storedFields().document(kFd.docId).get("id"),
                )
                val lVal = (lFd.fields[0] as Number).toDouble()
                val kVal = (kFd.fields[0] as Number).toDouble()
                assertTrue(abs(lVal - kVal) < 1e-6, "Overlap ratio score mismatch: Lucene=$lVal vs Kucene=$kVal")
            }

            // BBox distance value source parity
            val kOrigin = kCtx.getShapeFactory().pointXY(0.0, 0.0)
            val lOrigin = lCtx.getShapeFactory().pointXY(0.0, 0.0)
            val kDistDocs = kSearcher.searchFieldDocs(
                MatchAllDocsQuery,
                10,
                KuceneSort.of(kBBox.makeDistanceValueSource(kOrigin, 1.0).getSortField(false)),
            )
            val lDistDocs = lSearcher.search(
                LuceneMatchAllDocsQuery.INSTANCE,
                10,
                LuceneSort(lBBox.makeDistanceValueSource(lOrigin, 1.0).getSortField(false)),
            )
            for (i in lDistDocs.scoreDocs.indices) {
                val lFd = lDistDocs.scoreDocs[i] as org.apache.lucene.search.FieldDoc
                val kFd = kDistDocs.fieldDocs[i]
                val lVal = (lFd.fields[0] as Number).toDouble()
                val kVal = (kFd.fields[0] as Number).toDouble()
                assertTrue(abs(lVal - kVal) < 1e-5, "BBox distance mismatch: Lucene=$lVal vs Kucene=$kVal")
            }
        }
    }

    @Test
    fun prefixTreeTokensQueriesAndDistanceMatchLucene10_6() {
        val ptsAndBoxes = listOf(
            "p1" to listOf(-73.9857, 40.7484),
            "p2" to listOf(-73.9442, 40.6782),
            "p3" to listOf(-71.0589, 42.3601),
            "b1" to listOf(-74.05, -73.85, 40.65, 40.82),
            "b2" to listOf(-75.0, -70.0, 39.5, 43.0),
        )

        // Compare GeohashPrefixTree, QuadPrefixTree, and PackedQuadPrefixTree indexed tokens + queries
        val configs: List<Triple<String, KuceneSpatialPrefixTree, LuceneSpatialPrefixTree>> = listOf(
            Triple(
                "geohash",
                KuceneGeohashPrefixTree(kCtx, 6),
                LuceneGeohashPrefixTree(lCtx, 6),
            ),
            Triple(
                "quad",
                KuceneQuadPrefixTree(kCtx, 8),
                LuceneQuadPrefixTree(lCtx, 8),
            ),
            Triple(
                "packedQuad",
                KucenePackedQuadPrefixTree(kCtx, 8),
                LucenePackedQuadPrefixTree(lCtx, 8),
            ),
        )

        for ((name, kGrid, lGrid) in configs) {
            val kRpt = KuceneRPTStrategy(kGrid, "rpt").apply { pruneLeafyBranches = false }
            val lRpt = LuceneRPTStrategy(lGrid, "rpt").apply { setPruneLeafyBranches(false) }

            val kIndex = InMemoryIndex()
            val lDir = ByteBuffersDirectory()
            LuceneIndexWriter(lDir, LuceneIndexWriterConfig()).use { writer ->
                for ((id, coords) in ptsAndBoxes) {
                    val kShape = if (coords.size == 2) {
                        kCtx.getShapeFactory().pointXY(coords[0], coords[1])
                    } else {
                        kCtx.getShapeFactory().rect(coords[0], coords[1], coords[2], coords[3])
                    }
                    val lShape = if (coords.size == 2) {
                        lCtx.getShapeFactory().pointXY(coords[0], coords[1])
                    } else {
                        lCtx.getShapeFactory().rect(coords[0], coords[1], coords[2], coords[3])
                    }
                    kIndex.addDocument(
                        KuceneDocument(
                            listOf(KuceneStringField("id", id, stored = true)) + kRpt.createIndexableFields(kShape),
                        ),
                    )
                    writer.addDocument(
                        LuceneDocument().apply {
                            add(LuceneStringField("id", id, LuceneField.Store.YES))
                            for (f in lRpt.createIndexableFields(lShape)) add(f)
                        },
                    )
                }
            }

            val kSearcher = KuceneIndexSearcher(kIndex.asReader())
            LuceneDirectoryReader.open(lDir).use { lReader ->
                val lSearcher = LuceneIndexSearcher(lReader)

                // 1. Token parity for Geohash and Quad
                if (name == "geohash" || name == "quad") {
                    val kTerms = readKuceneTerms(kSearcher, "rpt")
                    val lTerms = readLuceneTermsBytes(lReader, "rpt").map { it.decodeToString() }
                    assertEquals(lTerms, kTerms, "Indexed cell tokens differ for $name")
                } else {
                    // PackedQuad encodes exact 8-byte cells as 16-char uppercase hex
                    val kBytes = readKuceneTerms(kSearcher, "rpt").map { it.fromHexBytes().toList() }
                    val lBytes = readLuceneTermsBytes(lReader, "rpt").map { it.toList() }
                    assertEquals(lBytes.size, kBytes.size, "PackedQuad term count mismatch")
                    assertEquals(lBytes.toSet(), kBytes.toSet(), "PackedQuad decoded byte tokens differ")
                }

                // 2. Prefix-tree queries (Intersects, IsWithin, Contains) parity
                val qRectK = kCtx.getShapeFactory().rect(-74.2, -73.8, 40.6, 40.9)
                val qRectL = lCtx.getShapeFactory().rect(-74.2, -73.8, 40.6, 40.9)
                for ((kOp, lOp) in listOf(
                    KuceneSpatialOperation.Intersects to LuceneSpatialOperation.Intersects,
                    KuceneSpatialOperation.IsWithin to LuceneSpatialOperation.IsWithin,
                    KuceneSpatialOperation.Contains to LuceneSpatialOperation.Contains,
                )) {
                    assertEquals(
                        luceneSearchIds(lSearcher, lRpt.makeQuery(LuceneSpatialArgs(lOp, qRectL))),
                        kuceneSearchIds(kSearcher, kRpt.makeQuery(KuceneSpatialArgs(kOp, qRectK))),
                        "$name $kOp mismatch",
                    )
                }
            }
        }

        // Compare TermQueryPrefixTreeStrategy + distance value source on points
        val kTq = KuceneTQStrategy(KuceneGeohashPrefixTree(kCtx, 6), "tq")
        val lTq = LuceneTQStrategy(LuceneGeohashPrefixTree(lCtx, 6), "tq")
        val ptIdxK = InMemoryIndex()
        val ptDirL = ByteBuffersDirectory()
        LuceneIndexWriter(ptDirL, LuceneIndexWriterConfig()).use { w ->
            for ((id, coords) in ptsAndBoxes.filter { it.second.size == 2 }) {
                ptIdxK.addDocument(
                    KuceneDocument(
                        listOf(KuceneStringField("id", id, stored = true)) +
                            kTq.createIndexableFields(kCtx.getShapeFactory().pointXY(coords[0], coords[1])),
                    ),
                )
                w.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        for (f in lTq.createIndexableFields(lCtx.getShapeFactory().pointXY(coords[0], coords[1]))) add(f)
                    },
                )
            }
        }
        val kPtSearcher = KuceneIndexSearcher(ptIdxK.asReader())
        LuceneDirectoryReader.open(ptDirL).use { lPtReader ->
            val lPtSearcher = LuceneIndexSearcher(lPtReader)
            assertEquals(
                luceneSearchIds(
                    lPtSearcher,
                    lTq.makeQuery(
                        LuceneSpatialArgs(
                            LuceneSpatialOperation.Intersects,
                            lCtx.getShapeFactory().circle(-73.9857, 40.7484, 1.0),
                        ),
                    ),
                ),
                kuceneSearchIds(
                    kPtSearcher,
                    kTq.makeQuery(
                        KuceneSpatialArgs(
                            KuceneSpatialOperation.Intersects,
                            kCtx.getShapeFactory().circle(-73.9857, 40.7484, 1.0),
                        ),
                    ),
                ),
            )
            val originK = kCtx.getShapeFactory().pointXY(-73.9857, 40.7484)
            val originL = lCtx.getShapeFactory().pointXY(-73.9857, 40.7484)
            val kD = kPtSearcher.searchFieldDocs(
                MatchAllDocsQuery,
                10,
                KuceneSort.of(kTq.makeDistanceValueSource(originK, 1.0).getSortField(false)),
            )
            val lD = lPtSearcher.search(
                LuceneMatchAllDocsQuery.INSTANCE,
                10,
                LuceneSort(lTq.makeDistanceValueSource(originL, 1.0).getSortField(false)),
            )
            for (i in lD.scoreDocs.indices) {
                val lFd = lD.scoreDocs[i] as org.apache.lucene.search.FieldDoc
                val kFd = kD.fieldDocs[i]
                assertTrue(
                    abs((lFd.fields[0] as Number).toDouble() - (kFd.fields[0] as Number).toDouble()) < 0.05,
                )
            }
        }
    }

    @Test
    fun dateRangePrefixTreeStrategyMatchesLucene10_6() {
        val kDrpt = KuceneDateRangePrefixTree.INSTANCE
        val lDrpt = LuceneDateRangePrefixTree(LuceneDateRangePrefixTree.DEFAULT_CAL)
        val kStrat = KuceneNRPTStrategy(kDrpt, "dates")
        val lStrat = LuceneNRPTStrategy(lDrpt, "dates")

        fun cal(year: Int, month: Int? = null, day: Int? = null): Calendar =
            Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.ROOT).apply {
                clear()
                set(Calendar.YEAR, year)
                if (month != null) set(Calendar.MONTH, month - 1)
                if (day != null) set(Calendar.DAY_OF_MONTH, day)
            }

        val kDocs = mapOf(
            "jan" to kDrpt.toUnitShape(UtcDateTime(2020, 1, precision = DateLevel.MONTH)),
            "q1" to kDrpt.toRangeShape(
                UtcDateTime(2020, 1, precision = DateLevel.MONTH),
                UtcDateTime(2020, 3, precision = DateLevel.MONTH),
            ),
            "summer" to kDrpt.parseShape("[2020-06-01 TO 2020-08-31]"),
        )
        val lDocs = mapOf(
            "jan" to lDrpt.toUnitShape(cal(2020, 1)),
            "q1" to lDrpt.toRangeShape(lDrpt.toUnitShape(cal(2020, 1)), lDrpt.toUnitShape(cal(2020, 3))),
            "summer" to lDrpt.toRangeShape(lDrpt.toUnitShape(cal(2020, 6, 1)), lDrpt.toUnitShape(cal(2020, 8, 31))),
        )

        val kIndex = InMemoryIndex()
        val lDir = ByteBuffersDirectory()
        LuceneIndexWriter(lDir, LuceneIndexWriterConfig()).use { writer ->
            for ((id, kShape) in kDocs) {
                kIndex.addDocument(
                    KuceneDocument(
                        listOf(KuceneStringField("id", id, stored = true)) + kStrat.createIndexableFields(kShape),
                    ),
                )
                writer.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        for (f in lStrat.createIndexableFields(lDocs.getValue(id))) add(f)
                    },
                )
            }
        }

        val kSearcher = KuceneIndexSearcher(kIndex.asReader())
        LuceneDirectoryReader.open(lDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)
            val kFeb = kDrpt.toUnitShape(UtcDateTime(2020, 2, precision = DateLevel.MONTH))
            val lFeb = lDrpt.toUnitShape(cal(2020, 2))
            val kFeb15 = kDrpt.toUnitShape(UtcDateTime(2020, 2, 15, precision = DateLevel.DAY))
            val lFeb15 = lDrpt.toUnitShape(cal(2020, 2, 15))
            val kQ1 = kDocs.getValue("q1")
            val lQ1 = lDocs.getValue("q1")

            assertEquals(
                luceneSearchIds(lSearcher, lStrat.makeQuery(LuceneSpatialArgs(LuceneSpatialOperation.Intersects, lFeb))),
                kuceneSearchIds(kSearcher, kStrat.makeQuery(KuceneSpatialArgs(KuceneSpatialOperation.Intersects, kFeb))),
            )
            assertEquals(
                luceneSearchIds(lSearcher, lStrat.makeQuery(LuceneSpatialArgs(LuceneSpatialOperation.IsWithin, lQ1))),
                kuceneSearchIds(kSearcher, kStrat.makeQuery(KuceneSpatialArgs(KuceneSpatialOperation.IsWithin, kQ1))),
            )
            assertEquals(
                luceneSearchIds(lSearcher, lStrat.makeQuery(LuceneSpatialArgs(LuceneSpatialOperation.Contains, lFeb15))),
                kuceneSearchIds(kSearcher, kStrat.makeQuery(KuceneSpatialArgs(KuceneSpatialOperation.Contains, kFeb15))),
            )
        }
    }

    @Test
    fun compositeFacetsAndPerCellHeatmapMatchLucene10_6() {
        val kRpt = KuceneRPTStrategy(KuceneGeohashPrefixTree(kCtx, 7), "rpt")
        val lRpt = LuceneRPTStrategy(LuceneGeohashPrefixTree(lCtx, 7), "rpt")
        val kSdv = KuceneSerializedDVStrategy(kCtx, "sdv")
        val lSdv = LuceneSerializedDVStrategy(lCtx, "sdv")
        val kComp = KuceneCompositeSpatialStrategy("comp", kRpt, kSdv)
        val lComp = LuceneCompositeSpatialStrategy("comp", lRpt, lSdv)

        val points = listOf(
            "p1" to (-73.9857 to 40.7484),
            "p2" to (-73.9442 to 40.6782),
            "p3" to (-74.0060 to 40.7128),
            "p4" to (-71.0589 to 42.3601),
            "p5" to (2.3522 to 48.8566),
        )

        val kIndex = InMemoryIndex()
        val lDir = ByteBuffersDirectory()
        LuceneIndexWriter(lDir, LuceneIndexWriterConfig()).use { writer ->
            for ((id, xy) in points) {
                kIndex.addDocument(
                    KuceneDocument(
                        listOf(KuceneStringField("id", id, stored = true)) +
                            kComp.createIndexableFields(kCtx.getShapeFactory().pointXY(xy.first, xy.second)),
                    ),
                )
                writer.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        for (f in lComp.createIndexableFields(lCtx.getShapeFactory().pointXY(xy.first, xy.second))) {
                            add(f)
                        }
                    },
                )
            }
        }

        val kSearcher = KuceneIndexSearcher(kIndex.asReader())
        LuceneDirectoryReader.open(lDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)
            for ((kOp, lOp) in listOf(
                KuceneSpatialOperation.Intersects to LuceneSpatialOperation.Intersects,
                KuceneSpatialOperation.IsWithin to LuceneSpatialOperation.IsWithin,
            )) {
                val kQ = kComp.makeQuery(KuceneSpatialArgs(kOp, kCtx.getShapeFactory().circle(-73.98, 40.72, 0.25)))
                val lQ = lComp.makeQuery(LuceneSpatialArgs(lOp, lCtx.getShapeFactory().circle(-73.98, 40.72, 0.25)))
                assertEquals(luceneSearchIds(lSearcher, lQ), kuceneSearchIds(kSearcher, kQ))
            }

            // Per-cell PrefixTreeFacetCounter parity
            val kFacets = LinkedHashMap<String, Int>()
            KuceneFacetCounter.compute(
                strategy = kRpt,
                context = kSearcher.getTopReaderContext(),
                topAcceptDocs = null,
                queryShape = kCtx.getShapeFactory().rect(-75.0, -70.0, 40.0, 43.0),
                facetLevel = 4,
                facetVisitor = object : KuceneFacetCounter.FacetVisitor() {
                    override fun visit(cell: KuceneCell, count: Int) {
                        kFacets[cell.getTokenStringNoLeaf()] = (kFacets[cell.getTokenStringNoLeaf()] ?: 0) + count
                    }
                },
            )
            val lFacets = LinkedHashMap<String, Int>()
            LuceneFacetCounter.compute(
                lRpt,
                lSearcher.topReaderContext,
                null,
                lCtx.getShapeFactory().rect(-75.0, -70.0, 40.0, 43.0),
                4,
                object : LuceneFacetCounter.FacetVisitor() {
                    override fun visit(cell: LuceneCell, count: Int) {
                        val tok = cell.getTokenBytesNoLeaf(null).utf8ToString()
                        lFacets[tok] = (lFacets[tok] ?: 0) + count
                    }
                },
            )
            assertEquals(lFacets, kFacets)

            // Exact per-cell HeatmapFacetCounter parity
            val kHeat = KuceneHeatmapFacetCounter.calcFacets(
                strategy = kRpt,
                context = kSearcher.getTopReaderContext(),
                topAcceptDocs = null,
                inputShape = kCtx.getShapeFactory().rect(-75.0, -70.0, 40.0, 43.0),
                facetLevel = 3,
                maxCells = 4096,
            )
            val lHeat = LuceneHeatmapFacetCounter.calcFacets(
                lRpt,
                lSearcher.topReaderContext,
                null,
                lCtx.getShapeFactory().rect(-75.0, -70.0, 40.0, 43.0),
                3,
                4096,
            )
            assertEquals(lHeat.columns, kHeat.columns)
            assertEquals(lHeat.rows, kHeat.rows)
            for (x in 0 until lHeat.columns) {
                for (y in 0 until lHeat.rows) {
                    assertEquals(lHeat.getCount(x, y), kHeat.getCount(x, y), "Heatmap cell ($x,$y) mismatch")
                }
            }
        }
    }

    @Test
    fun geo3dShapeFactoryAndDistanceCalculatorMatchLucene10_6() {
        val kFactory = KuceneGeo3dSpatialContextFactory(KucenePlanetModel.WGS84)
        val kGeo3dCtx = kFactory.newSpatialContext()
        val kGsf = kGeo3dCtx.getShapeFactory() as KuceneGeo3dShapeFactory

        val lFactory = LuceneGeo3dSpatialContextFactory().apply { planetModel = LucenePlanetModel.WGS84 }
        val lGeo3dCtx = lFactory.newSpatialContext()
        val lGsf = lGeo3dCtx.getShapeFactory() as LuceneGeo3dShapeFactory

        val kP1 = kGsf.pointXY(-73.9857, 40.7484)
        val kP2 = kGsf.pointXY(-71.0589, 42.3601)
        val lP1 = lGsf.pointXY(-73.9857, 40.7484)
        val lP2 = lGsf.pointXY(-71.0589, 42.3601)

        assertTrue(
            abs(kGeo3dCtx.getDistCalc().distance(kP1, kP2) - lGeo3dCtx.getDistCalc().distance(lP1, lP2)) < 1e-9,
        )

        val kRect = kGsf.rect(-74.5, -73.5, 40.4, 41.0)
        val lRect = lGsf.rect(-74.5, -73.5, 40.4, 41.0)
        val kCircle = kGsf.circle(-73.9857, 40.7484, 0.5)
        val lCircle = lGsf.circle(-73.9857, 40.7484, 0.5)

        fun mapRel(r: L4jSpatialRelation): KuceneSpatialRelation = when (r) {
            L4jSpatialRelation.CONTAINS -> KuceneSpatialRelation.CONTAINS
            L4jSpatialRelation.WITHIN -> KuceneSpatialRelation.WITHIN
            L4jSpatialRelation.DISJOINT -> KuceneSpatialRelation.DISJOINT
            L4jSpatialRelation.INTERSECTS -> KuceneSpatialRelation.INTERSECTS
        }

        assertEquals(mapRel(lCircle.relate(lP1)), kCircle.relate(kP1))
        assertEquals(mapRel(lCircle.relate(lP2)), kCircle.relate(kP2))
        assertEquals(mapRel(lRect.relate(lCircle)), kRect.relate(kCircle))
    }

    @Test
    fun lucene10CodecRoundTripSupportsAllSpatialStrategies() {
        val kDir = ByteArrayDirectory()
        val ptStrategy = KucenePointVectorStrategy.newInstance(kCtx, "pt")
        val bboxStrategy = KuceneBBoxStrategy.newInstance(kCtx, "bbox")
        val rptStrategy = KuceneRPTStrategy(KuceneQuadPrefixTree(kCtx, 10), "rpt")
        val sdvStrategy = KuceneSerializedDVStrategy(kCtx, "sdv")

        val p1 = kCtx.getShapeFactory().pointXY(-73.9857, 40.7484)
        val b1 = kCtx.getShapeFactory().rect(-74.0, -73.9, 40.7, 40.8)
        KuceneWriter(kDir, KuceneWriterConfig()).use { writer ->
            writer.addDocument(
                KuceneDocument(
                    listOf(KuceneStringField("id", "doc1", stored = true)) +
                        ptStrategy.createIndexableFields(p1) +
                        bboxStrategy.createIndexableFields(b1) +
                        rptStrategy.createIndexableFields(p1) +
                        sdvStrategy.createIndexableFields(b1),
                ),
            )
            writer.commit()
        }

        Lucene10IndexReader.open(kDir).asStoreReader().use { reader ->
            val searcher = KuceneIndexSearcher(reader)
            assertEquals(
                setOf("doc1"),
                kuceneSearchIds(
                    searcher,
                    ptStrategy.makeQuery(KuceneSpatialArgs(KuceneSpatialOperation.Intersects, b1)),
                ),
            )
            assertEquals(
                setOf("doc1"),
                kuceneSearchIds(
                    searcher,
                    bboxStrategy.makeQuery(KuceneSpatialArgs(KuceneSpatialOperation.Contains, p1.getBoundingBox())),
                ),
            )
            assertEquals(
                setOf("doc1"),
                kuceneSearchIds(
                    searcher,
                    rptStrategy.makeQuery(KuceneSpatialArgs(KuceneSpatialOperation.Intersects, b1)),
                ),
            )
            assertEquals(
                setOf("doc1"),
                kuceneSearchIds(
                    searcher,
                    sdvStrategy.makeQuery(KuceneSpatialArgs(KuceneSpatialOperation.Contains, p1)),
                ),
            )
        }
    }

    @Test
    fun numberRangePrefixTreeStrategyCalcFacetsMatchesLucene10_6() {
        val kDrpt = KuceneDateRangePrefixTree.INSTANCE
        val lDrpt = LuceneDateRangePrefixTree(LuceneDateRangePrefixTree.DEFAULT_CAL)
        val kStrat = KuceneNRPTStrategy(kDrpt, "dates")
        val lStrat = LuceneNRPTStrategy(lDrpt, "dates")

        fun cal(year: Int, month: Int? = null, day: Int? = null): Calendar =
            Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.ROOT).apply {
                clear()
                set(Calendar.YEAR, year)
                if (month != null) set(Calendar.MONTH, month - 1)
                if (day != null) set(Calendar.DAY_OF_MONTH, day)
            }

        // Split across two segments to verify multi-segment aggregation and sorted parent keys
        val kDocs1 = listOf(
            "d_2020_jan" to kDrpt.toUnitShape(UtcDateTime(2020, 1, precision = DateLevel.MONTH)),
            "d_2020_q1" to kDrpt.toRangeShape(
                UtcDateTime(2020, 1, precision = DateLevel.MONTH),
                UtcDateTime(2020, 3, precision = DateLevel.MONTH),
            ),
            "d_2019_2021" to kDrpt.parseShape("[2019 TO 2021]"),
        )
        val lDocs1 = listOf(
            "d_2020_jan" to lDrpt.toUnitShape(cal(2020, 1)),
            "d_2020_q1" to lDrpt.toRangeShape(lDrpt.toUnitShape(cal(2020, 1)), lDrpt.toUnitShape(cal(2020, 3))),
            "d_2019_2021" to lDrpt.toRangeShape(lDrpt.toUnitShape(cal(2019)), lDrpt.toUnitShape(cal(2021))),
        )
        val kDocs2 = listOf(
            "d_2020_jan15" to kDrpt.toUnitShape(UtcDateTime(2020, 1, 15, precision = DateLevel.DAY)),
            "d_2020_feb10" to kDrpt.toUnitShape(UtcDateTime(2020, 2, 10, precision = DateLevel.DAY)),
            "d_all" to kDrpt.parseShape("[* TO *]"),
            "d_2020_year" to kDrpt.toUnitShape(UtcDateTime(2020, precision = DateLevel.YEAR)),
        )
        val lDocs2 = listOf(
            "d_2020_jan15" to lDrpt.toUnitShape(cal(2020, 1, 15)),
            "d_2020_feb10" to lDrpt.toUnitShape(cal(2020, 2, 10)),
            "d_all" to lDrpt.parseShape("[* TO *]"),
            "d_2020_year" to lDrpt.toUnitShape(cal(2020)),
        )

        val kDir = ByteArrayDirectory()
        val lDir = ByteBuffersDirectory()
        KuceneWriter(kDir, KuceneWriterConfig().setMaxBufferedDocs(3)).use { kw ->
            for ((id, s) in kDocs1 + kDocs2) {
                kw.addDocument(KuceneDocument(listOf(KuceneStringField("id", id, stored = true)) + kStrat.createIndexableFields(s)))
                if (id == "d_2019_2021") kw.flush()
            }
            kw.commit()
        }
        LuceneIndexWriter(lDir, LuceneIndexWriterConfig().setMaxBufferedDocs(3)).use { lw ->
            for ((id, s) in lDocs1 + lDocs2) {
                lw.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        for (f in lStrat.createIndexableFields(s)) add(f)
                    },
                )
                if (id == "d_2019_2021") lw.flush()
            }
            lw.commit()
        }

        Lucene10IndexReader.open(kDir).asStoreReader().use { kReader ->
            LuceneDirectoryReader.open(lDir).use { lReader ->
                val kTopCtx = KuceneIndexSearcher(kReader).getTopReaderContext()
                // Overload 1: (start, end) -> level 3 (DAY under MONTH)
                val kStart = kDrpt.toUnitShape(UtcDateTime(2020, 1, precision = DateLevel.MONTH))
                val kEnd = kDrpt.toUnitShape(UtcDateTime(2020, 3, precision = DateLevel.MONTH))
                val lStart = lDrpt.toUnitShape(cal(2020, 1))
                val lEnd = lDrpt.toUnitShape(cal(2020, 3))
                val kF1 = kStrat.calcFacets(kTopCtx, null, kStart, kEnd)
                val lF1 = lStrat.calcFacets(lReader.context, null, lStart, lEnd)
                assertEquals(lF1.detailLevel, kF1.detailLevel)
                assertEquals(lF1.topLeaves, kF1.topLeaves)
                assertEquals(lF1.parents.size, kF1.parents.size)
                assertEquals(lF1.parents.keys.map { it.toString() }, kF1.parents.keys.map { it.toString() })
                for ((lk, lv) in lF1.parents) {
                    val kv = kF1.parents.entries.first { it.key.toString() == lk.toString() }.value
                    assertEquals(lv.parentLeaves, kv.parentLeaves)
                    assertEquals(lv.childCountsLen, kv.childCountsLen)
                    assertEquals(lv.childCounts?.toList(), kv.childCounts?.toList())
                }
                assertEquals(lF1.toString(), kF1.toString())

                // Overload 2: (facetRange = null, level = 4 -> MONTH under YEAR)
                val kF2 = kStrat.calcFacets(kTopCtx, null, null, DateLevel.MONTH.treeLevel)
                val lF2 = lStrat.calcFacets(lReader.context, null, null, DateLevel.MONTH.treeLevel)
                assertEquals(lF2.detailLevel, kF2.detailLevel)
                assertEquals(lF2.topLeaves, kF2.topLeaves)
                assertEquals(lF2.parents.keys.map { it.toString() }, kF2.parents.keys.map { it.toString() })
                for ((lk, lv) in lF2.parents) {
                    val kv = kF2.parents.entries.first { it.key.toString() == lk.toString() }.value
                    assertEquals(lv.parentLeaves, kv.parentLeaves)
                    assertEquals(lv.childCountsLen, kv.childCountsLen)
                    assertEquals(lv.childCounts?.toList(), kv.childCounts?.toList())
                }
                assertEquals(lF2.toString(), kF2.toString())

                // Overload 2 with explicit range shape spanning 2019..2021 at level 4 (MONTH under YEAR)
                val kF3 = kStrat.calcFacets(kTopCtx, null, kDrpt.parseShape("[2019 TO 2021]"), DateLevel.MONTH.treeLevel)
                val lF3 = lStrat.calcFacets(lReader.context, null, lDrpt.parseShape("[2019 TO 2021]"), DateLevel.MONTH.treeLevel)
                assertEquals(lF3.topLeaves, kF3.topLeaves)
                assertEquals(lF3.toString(), kF3.toString())
            }
        }
    }

    @Test
    fun valueSourcesFactoryParserUnsupportedOpBinaryCodecAndPruningMatchLucene10_6() {
        // SpatialPrefixTreeFactory.makeSPT
        for (name in listOf("geohash", "quad", "packedQuad")) {
            val args = mutableMapOf("prefixTree" to name, "maxLevels" to "6")
            val kTree = KuceneSPTFactory.makeSPT(args, kCtx)
            val lTree = LuceneSPTFactory.makeSPT(args, null, lCtx)
            assertEquals(lTree.maxLevels, kTree.getMaxLevels())
            assertEquals(lTree.getDistanceForLevel(4), kTree.getDistanceForLevel(4), 1e-12)
        }

        // UnsupportedSpatialOperation
        val kPt = KucenePointVectorStrategy.newInstance(kCtx, "pt")
        val lPt = LucenePointVectorStrategy.newInstance(lCtx, "pt")
        val kBox = kCtx.getShapeFactory().rect(-10.0, 10.0, -10.0, 10.0)
        val lBox = lCtx.shapeFactory.rect(-10.0, 10.0, -10.0, 10.0)
        assertFailsWith<KuceneUnsupportedSpatialOperation> {
            kPt.makeQuery(KuceneSpatialArgs(KuceneSpatialOperation.Contains, kBox))
        }
        assertFailsWith<LuceneUnsupportedSpatialOperation> {
            lPt.makeQuery(LuceneSpatialArgs(LuceneSpatialOperation.Contains, lBox))
        }
        val kTq = KuceneTQStrategy(KuceneGeohashPrefixTree(kCtx, 6), "tq")
        val lTq = LuceneTQStrategy(LuceneGeohashPrefixTree(lCtx, 6), "tq")
        assertFailsWith<KuceneUnsupportedSpatialOperation> {
            kTq.makeQuery(KuceneSpatialArgs(KuceneSpatialOperation.IsWithin, kBox))
        }
        assertFailsWith<LuceneUnsupportedSpatialOperation> {
            lTq.makeQuery(LuceneSpatialArgs(LuceneSpatialOperation.IsWithin, lBox))
        }

        // SpatialArgsParser
        val kParser = KuceneSpatialArgsParser()
        val lParser = LuceneSpatialArgsParser()
        val kParsed = kParser.parse("IsWithin(ENVELOPE(-10, 10, 5, -5)) distErrPct=0.1", kCtx)
        val lParsed = lParser.parse("IsWithin(ENVELOPE(-10, 10, 5, -5)) distErrPct=0.1", lCtx)
        assertEquals(lParsed.operation.name, kParsed.operation.name)
        assertEquals(lParsed.distErrPct, kParsed.distErrPct)
        val kPr = kParsed.shape.getBoundingBox()
        val lPr = lParsed.shape.boundingBox
        assertEquals(lPr.minX, kPr.getMinX(), 1e-12)
        assertEquals(lPr.maxX, kPr.getMaxX(), 1e-12)
        assertEquals(lPr.minY, kPr.getMinY(), 1e-12)
        assertEquals(lPr.maxY, kPr.getMaxY(), 1e-12)

        // ShapeAreaValueSource (geo + planar) and CachingDoubleValueSource
        val kBBox = KuceneBBoxStrategy.newInstance(kCtx, "bbox")
        val lBBox = LuceneBBoxStrategy.newInstance(lCtx, "bbox")
        val kIndex = InMemoryIndex()
        val lDir = ByteBuffersDirectory()
        LuceneIndexWriter(lDir, LuceneIndexWriterConfig()).use { lw ->
            val rects = listOf(
                listOf(-1.0, 1.0, -1.0, 1.0),
                listOf(-5.0, 5.0, 10.0, 15.0),
            )
            for ((i, r) in rects.withIndex()) {
                val kr = kCtx.getShapeFactory().rect(r[0], r[1], r[2], r[3])
                val lr = lCtx.shapeFactory.rect(r[0], r[1], r[2], r[3])
                kIndex.addDocument(KuceneDocument(listOf(KuceneStringField("id", "d$i", stored = true)) + kBBox.createIndexableFields(kr)))
                lw.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", "d$i", LuceneField.Store.YES))
                        for (f in lBBox.createIndexableFields(lr)) add(f)
                    },
                )
            }
        }
        val kLeaf = KuceneIndexSearcher(kIndex.asReader()).getTopReaderContext().leaves().single()
        LuceneDirectoryReader.open(lDir).use { lReader ->
            val lLeaf = lReader.leaves().single()
            for (geo in listOf(false, true)) {
                val kArea = KuceneCachingDoubleValueSource(KuceneShapeAreaValueSource(kBBox.makeShapeValueSource(), kCtx, geoArea = geo))
                val lArea = LuceneCachingDoubleValueSource(LuceneShapeAreaValueSource(lBBox.makeShapeValueSource(), lCtx, geo, 1.0))
                val kVals = kArea.getValues(HashMap(), kLeaf)
                val lVals = lArea.getValues(lLeaf, null)
                for (doc in 0 until 2) {
                    assertTrue(kVals.exists(doc))
                    assertTrue(lVals.advanceExact(doc))
                    assertEquals(lVals.doubleValue(), kVals.doubleVal(doc), 1e-6)
                    // Second read hits cache
                    assertEquals(lVals.doubleValue(), kVals.doubleVal(doc), 1e-6)
                }
            }
        }

        // Geo3dBinaryCodec round-trip bounds parity
        val kG3Factory = KuceneGeo3dSpatialContextFactory(KucenePlanetModel.WGS84)
        val kG3Ctx = kG3Factory.newSpatialContext()
        val kG3Sf = kG3Ctx.getShapeFactory() as KuceneGeo3dShapeFactory
        val lG3Factory = LuceneGeo3dSpatialContextFactory().apply { planetModel = LucenePlanetModel.WGS84 }
        val lG3Ctx = lG3Factory.newSpatialContext()
        val lG3Sf = lG3Ctx.getShapeFactory() as LuceneGeo3dShapeFactory
        val kRect3d = kG3Sf.rect(-74.5, -73.5, 40.4, 41.0)
        val lRect3d = lG3Sf.rect(-74.5, -73.5, 40.4, 41.0)
        val kCodec = kG3Ctx.getBinaryCodec()
        val lCodec = lG3Ctx.binaryCodec
        val kDecoded = kCodec.readShape(kCodec.writeShape(kRect3d))
        val lBaos = java.io.ByteArrayOutputStream()
        lCodec.writeShape(java.io.DataOutputStream(lBaos), lRect3d)
        val lDecoded = lCodec.readShape(java.io.DataInputStream(java.io.ByteArrayInputStream(lBaos.toByteArray())))
        assertEquals(lDecoded.boundingBox.minX, kDecoded.getBoundingBox().getMinX(), 1e-4)
        assertEquals(lDecoded.boundingBox.maxX, kDecoded.getBoundingBox().getMaxX(), 1e-4)
        assertEquals(lDecoded.boundingBox.minY, kDecoded.getBoundingBox().getMinY(), 1e-4)
        assertEquals(lDecoded.boundingBox.maxY, kDecoded.getBoundingBox().getMaxY(), 1e-4)

        // RecursivePrefixTreeStrategy with pruneLeafyBranches = true (CellCanPrune)
        val kPrune = KuceneRPTStrategy(KuceneQuadPrefixTree(kCtx, 6), "rp").apply { pruneLeafyBranches = true }
        val lPrune = LuceneRPTStrategy(LuceneQuadPrefixTree(lCtx, 6), "rp").apply { isPruneLeafyBranches = true }
        val kPruneTerms = kPrune.createIndexableFields(kBox).map { (it as KuceneStringField).value }.toSet()
        val lPruneTerms = lPrune.createIndexableFields(lBox).flatMap { f ->
            val ts = f.tokenStream(null, null)
            val attr = ts.getAttribute(org.apache.lucene.analysis.tokenattributes.TermToBytesRefAttribute::class.java)
            ts.reset()
            buildList {
                while (ts.incrementToken()) add(attr.bytesRef.utf8ToString())
                ts.end()
                ts.close()
            }
        }.toSet()
        assertEquals(lPruneTerms, kPruneTerms)
    }
}
