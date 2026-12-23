package com.oddlyclever.kucene.spatial

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.spatial.bbox.BBoxStrategy
import com.oddlyclever.kucene.spatial.composite.CompositeSpatialStrategy
import com.oddlyclever.kucene.spatial.prefix.HeatmapFacetCounter
import com.oddlyclever.kucene.spatial.prefix.NumberRangePrefixTreeStrategy
import com.oddlyclever.kucene.spatial.prefix.PrefixTreeFacetCounter
import com.oddlyclever.kucene.spatial.prefix.RecursivePrefixTreeStrategy
import com.oddlyclever.kucene.spatial.prefix.TermQueryPrefixTreeStrategy
import com.oddlyclever.kucene.spatial.prefix.tree.Cell
import com.oddlyclever.kucene.spatial.prefix.tree.DateLevel
import com.oddlyclever.kucene.spatial.prefix.tree.DateRangePrefixTree
import com.oddlyclever.kucene.spatial.prefix.tree.GeohashPrefixTree
import com.oddlyclever.kucene.spatial.prefix.tree.NumberRangePrefixTree
import com.oddlyclever.kucene.spatial.prefix.tree.PackedQuadPrefixTree
import com.oddlyclever.kucene.spatial.prefix.tree.QuadPrefixTree
import com.oddlyclever.kucene.spatial.prefix.tree.UtcDateTime
import com.oddlyclever.kucene.spatial.query.SpatialArgs
import com.oddlyclever.kucene.spatial.query.SpatialArgsParser
import com.oddlyclever.kucene.spatial.query.SpatialOperation
import com.oddlyclever.kucene.spatial.serialized.SerializedDVStrategy
import com.oddlyclever.kucene.spatial.shape.DistanceUtils
import com.oddlyclever.kucene.spatial.shape.GeohashUtils
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import com.oddlyclever.kucene.spatial.shape.SpatialRelation
import com.oddlyclever.kucene.spatial.spatial4j.Geo3dShapeFactory
import com.oddlyclever.kucene.spatial.spatial4j.Geo3dSpatialContextFactory
import com.oddlyclever.kucene.spatial.vector.PointVectorStrategy
import com.oddlyclever.kucene.spatial3d.geom.PlanetModel
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpatialExtrasTest {
    private val geo = SpatialContext.GEO
    private val sf = geo.getShapeFactory()

    private fun indexDocs(
        strategy: SpatialStrategy,
        shapesById: Map<String, com.oddlyclever.kucene.spatial.shape.Shape>,
    ): InMemoryIndex {
        val index = InMemoryIndex()
        for ((id, shape) in shapesById) {
            val fields = buildList {
                add(StringField("id", id, stored = true))
                addAll(strategy.createIndexableFields(shape))
            }
            index.addDocument(Document(fields))
        }
        return index
    }

    private fun searchIds(searcher: IndexSearcher, query: com.oddlyclever.kucene.Query): Set<String> {
        val hits = searcher.search(query, 50)
        return hits.scoreDocs.map { searcher.storedFields().document(it.docId).get("id")!! }.toSet()
    }

    @Test
    fun shapesBinaryCodecAndWktParserRoundTrip() {
        val pt = sf.pointXY(-73.9857, 40.7484)
        val rect = sf.rect(-74.0, -73.0, 40.0, 41.0)
        val circle = sf.circle(pt, 0.5)
        val coll = sf.multiShape(listOf(pt, rect))

        val codec = geo.getBinaryCodec()
        assertEquals(pt, codec.readShape(codec.writeShape(pt)))
        assertEquals(rect, codec.readShape(codec.writeShape(rect)))
        assertEquals(circle, codec.readShape(codec.writeShape(circle)))
        assertEquals(coll, codec.readShape(codec.writeShape(coll)))

        val parsed = SpatialArgsParser().parse("Intersects(ENVELOPE(-10, 10, 20, -20)) distErrPct=0.05", geo)
        assertEquals(SpatialOperation.Intersects, parsed.operation)
        assertEquals(sf.rect(-10.0, 10.0, -20.0, 20.0), parsed.shape)
        assertEquals(0.05, parsed.distErrPct)

        val hash = GeohashUtils.encodeLatLon(40.7484, -73.9857, 8)
        val decoded = GeohashUtils.decode(hash, geo)
        assertTrue(abs(decoded.getY() - 40.7484) < 0.01)
        assertTrue(abs(decoded.getX() - -73.9857) < 0.01)
    }

    @Test
    fun datelineRectangleRelations() {
        val crossing = sf.rect(170.0, -170.0, -10.0, 10.0)
        assertTrue(crossing.getCrossesDateLine())
        assertEquals(20.0, crossing.getWidth(), 1e-9)
        assertEquals(SpatialRelation.CONTAINS, crossing.relate(sf.pointXY(175.0, 0.0)))
        assertEquals(SpatialRelation.CONTAINS, crossing.relate(sf.pointXY(-175.0, 0.0)))
        assertEquals(SpatialRelation.DISJOINT, crossing.relate(sf.pointXY(0.0, 0.0)))
        assertEquals(SpatialRelation.INTERSECTS, crossing.relate(sf.rect(160.0, 175.0, -5.0, 5.0)))
    }

    @Test
    fun pointVectorStrategyQueriesAndDistanceSort() {
        val strategy = PointVectorStrategy.newInstance(geo, "loc")
        val nyc = sf.pointXY(-73.9857, 40.7484)
        val boston = sf.pointXY(-71.0589, 42.3601)
        val london = sf.pointXY(-0.1276, 51.5072)

        val index = indexDocs(strategy, mapOf("nyc" to nyc, "boston" to boston, "london" to london))
        val searcher = IndexSearcher(index.asReader())

        val nearNyc = strategy.makeQuery(SpatialArgs(SpatialOperation.Intersects, sf.circle(nyc, 5.0)))
        assertEquals(setOf("nyc", "boston"), searchIds(searcher, nearNyc))

        val distSort = Sort.of(strategy.makeDistanceValueSource(nyc, 1.0).getSortField(false))
        val sorted = searcher.search(
            strategy.makeQuery(SpatialArgs(SpatialOperation.IsWithin, sf.rect(-180.0, 180.0, -90.0, 90.0))),
            10,
            distSort,
        )
        val ids = sorted.scoreDocs.map { searcher.storedFields().document(it.docId).get("id") }
        assertEquals(listOf("nyc", "boston", "london"), ids)
    }

    @Test
    fun bboxStrategyPredicatesAndOverlapRatio() {
        val strategy = BBoxStrategy.newInstance(geo, "bbox")
        val docs = mapOf(
            "small_in" to sf.rect(-5.0, 5.0, -5.0, 5.0),
            "big_contain" to sf.rect(-20.0, 20.0, -20.0, 20.0),
            "partial" to sf.rect(8.0, 15.0, 0.0, 10.0),
            "far" to sf.rect(50.0, 60.0, 40.0, 50.0),
            "xdl" to sf.rect(175.0, -175.0, -5.0, 5.0),
        )
        val index = indexDocs(strategy, docs)
        val searcher = IndexSearcher(index.asReader())
        val qBox = sf.rect(-10.0, 10.0, -10.0, 10.0)

        assertEquals(
            setOf("small_in", "big_contain", "partial"),
            searchIds(searcher, strategy.makeQuery(SpatialArgs(SpatialOperation.Intersects, qBox))),
        )
        assertEquals(
            setOf("small_in"),
            searchIds(searcher, strategy.makeQuery(SpatialArgs(SpatialOperation.IsWithin, qBox))),
        )
        assertEquals(
            setOf("big_contain"),
            searchIds(searcher, strategy.makeQuery(SpatialArgs(SpatialOperation.Contains, qBox))),
        )
        assertEquals(
            setOf("far", "xdl"),
            searchIds(searcher, strategy.makeQuery(SpatialArgs(SpatialOperation.IsDisjointTo, qBox))),
        )
        assertEquals(
            setOf("xdl"),
            searchIds(
                searcher,
                strategy.makeQuery(SpatialArgs(SpatialOperation.Intersects, sf.rect(178.0, -178.0, -2.0, 2.0))),
            ),
        )

        val overlapSort = Sort.of(strategy.makeOverlapRatioValueSource(qBox).getSortField(true))
        val ranked = searcher.search(strategy.makeQuery(SpatialArgs(SpatialOperation.Intersects, qBox)), 10, overlapSort)
        val bestId = searcher.storedFields().document(ranked.scoreDocs.first().docId).get("id")
        assertEquals("small_in", bestId)
    }

    @Test
    fun prefixTreesAndFacetsAndHeatmap() {
        val trees = listOf(
            GeohashPrefixTree(geo, 8),
            QuadPrefixTree(geo, 10),
            PackedQuadPrefixTree(geo, 12),
        )
        val queryCircle = sf.circle(sf.pointXY(-73.98, 40.75), 1.0)
        for (tree in trees) {
            val rpt = RecursivePrefixTreeStrategy(tree, "rpt")
            val index = indexDocs(
                rpt,
                mapOf(
                    "manhattan" to sf.pointXY(-73.9857, 40.7484),
                    "brooklyn" to sf.pointXY(-73.9442, 40.6782),
                    "paris" to sf.pointXY(2.3522, 48.8566),
                    "ny_box" to sf.rect(-74.1, -73.8, 40.6, 40.85),
                ),
            )
            val searcher = IndexSearcher(index.asReader())

            val hits = searchIds(searcher, rpt.makeQuery(SpatialArgs(SpatialOperation.Intersects, queryCircle)))
            assertEquals(setOf("manhattan", "brooklyn", "ny_box"), hits, "Failed for ${tree::class.simpleName}")

            val withinHits = searchIds(
                searcher,
                rpt.makeQuery(SpatialArgs(SpatialOperation.IsWithin, sf.rect(-74.5, -73.5, 40.4, 41.0))),
            )
            assertEquals(setOf("manhattan", "brooklyn", "ny_box"), withinHits, "Within failed for ${tree::class.simpleName}")

            val facetCounts = mutableListOf<Pair<Cell, Int>>()
            PrefixTreeFacetCounter.compute(
                strategy = rpt,
                context = searcher.getTopReaderContext(),
                topAcceptDocs = null,
                queryShape = sf.rect(-75.0, -73.0, 40.0, 41.5),
                facetLevel = 4,
                facetVisitor = object : PrefixTreeFacetCounter.FacetVisitor() {
                    override fun visit(cell: Cell, count: Int) {
                        facetCounts.add(cell to count)
                    }
                },
            )
            assertTrue(facetCounts.sumOf { it.second } >= 3)

            val heatmap = HeatmapFacetCounter.calcFacets(
                strategy = rpt,
                context = searcher.getTopReaderContext(),
                topAcceptDocs = null,
                inputShape = sf.rect(-75.0, -73.0, 40.0, 41.5),
                facetLevel = 3,
                maxCells = 4096,
            )
            assertTrue(heatmap.counts.sum() >= 3)
        }

        val tqStrategy = TermQueryPrefixTreeStrategy(GeohashPrefixTree(geo, 8), "tq")
        val tqIdx = indexDocs(
            tqStrategy,
            mapOf("manhattan" to sf.pointXY(-73.9857, 40.7484), "paris" to sf.pointXY(2.3522, 48.8566)),
        )
        assertEquals(
            setOf("manhattan"),
            searchIds(IndexSearcher(tqIdx.asReader()), tqStrategy.makeQuery(SpatialArgs(SpatialOperation.Intersects, queryCircle))),
        )
    }

    @Test
    fun dateRangePrefixTreeStrategyQueries() {
        val drpt = DateRangePrefixTree.INSTANCE
        val strategy = NumberRangePrefixTreeStrategy(drpt, "dates")

        val jan = drpt.parseShape("2020-01")
        val q1 = drpt.toRangeShape(
            UtcDateTime(2020, 1, 1, precision = DateLevel.MONTH),
            UtcDateTime(2020, 3, 1, precision = DateLevel.MONTH),
        )
        val summer = drpt.parseShape("[2020-06-01 TO 2020-08-31]")

        val index = indexDocs(strategy, mapOf("jan" to jan, "q1" to q1, "summer" to summer))
        val searcher = IndexSearcher(index.asReader())

        val febQuery = drpt.parseShape("2020-02")
        assertEquals(
            setOf("q1"),
            searchIds(searcher, strategy.makeQuery(SpatialArgs(SpatialOperation.Intersects, febQuery))),
        )
        assertEquals(
            setOf("jan", "q1"),
            searchIds(searcher, strategy.makeQuery(SpatialArgs(SpatialOperation.IsWithin, q1))),
        )
        assertEquals(
            setOf("q1"),
            searchIds(searcher, strategy.makeQuery(SpatialArgs(SpatialOperation.Contains, drpt.parseShape("2020-02-15")))),
        )

        val facets = strategy.calcFacets(
            searcher.getTopReaderContext(),
            null,
            drpt.parseShape("2020-01") as NumberRangePrefixTree.UnitNRShape,
            drpt.parseShape("2020-12") as NumberRangePrefixTree.UnitNRShape,
        )
        assertEquals(DateLevel.DAY.treeLevel, facets.detailLevel)
        assertTrue(facets.parents.isNotEmpty())
        assertTrue(facets.toString().startsWith("Facets: level=${facets.detailLevel} topLeaves=${facets.topLeaves}"))
    }

    @Test
    fun compositeAndSerializedStrategiesWithGeo3dShapes() {
        val factory = Geo3dSpatialContextFactory(PlanetModel.WGS84)
        val geo3dCtx = factory.newSpatialContext()
        val gsf = geo3dCtx.getShapeFactory() as Geo3dShapeFactory

        val rpt = RecursivePrefixTreeStrategy(GeohashPrefixTree(geo3dCtx, 8), "comp_rpt")
        val sdv = SerializedDVStrategy(geo3dCtx, "comp_sdv")
        val composite = CompositeSpatialStrategy("comp", rpt, sdv)

        val triangle = gsf.polygon(
            listOf(
                gsf.pointXY(-74.1, 40.6),
                gsf.pointXY(-73.7, 40.6),
                gsf.pointXY(-73.9, 40.9),
            ),
        )
        val outside = gsf.pointXY(-70.0, 40.0)

        val index = indexDocs(composite, mapOf("tri" to triangle, "out" to outside))
        val searcher = IndexSearcher(index.asReader())

        val qCircle = gsf.circle(-73.9, 40.72, 0.25)
        val matched = searchIds(searcher, composite.makeQuery(SpatialArgs(SpatialOperation.Intersects, qCircle)))
        assertEquals(setOf("tri"), matched)
        assertFalse("out" in matched)
    }

    // End of common spatial tests
}
