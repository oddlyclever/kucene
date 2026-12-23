package com.oddlyclever.kucene.spatial

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.spatial.prefix.RecursivePrefixTreeStrategy
import com.oddlyclever.kucene.spatial.prefix.tree.GeohashPrefixTree
import com.oddlyclever.kucene.spatial.spatial4j.Geo3dShapeFactory
import com.oddlyclever.kucene.spatial.spatial4j.Geo3dSpatialContextFactory
import com.oddlyclever.kucene.spatial.shape.SpatialContext
import org.apache.lucene.spatial.spatial4j.Geo3dSpatialContextFactory as LuceneGeo3dSpatialContextFactory
import org.apache.lucene.spatial3d.geom.PlanetModel as LucenePlanetModel
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LuceneSpatialExtrasMethodGapsParityTest {

    @Test
    fun prefixTreeStrategyCalcFacetsAndCellIteratorNextFromMatchExpectations() {
        val ctx = SpatialContext.GEO
        val grid = GeohashPrefixTree(ctx, 4)
        val strategy = RecursivePrefixTreeStrategy(grid, "geo")

        val index = InMemoryIndex(StandardAnalyzer)
        for (pt in listOf(ctx.getShapeFactory().pointXY(10.0, 20.0), ctx.getShapeFactory().pointXY(11.0, 21.0))) {
            val doc = Document(strategy.createIndexableFields(pt).toList())
            index.addDocument(doc)
        }
        val reader = index.asReader()
        val topCtx = IndexSearcher(reader).getTopReaderContext()
        val heatmap = strategy.calcFacets(topCtx, null, ctx.getWorldBounds(), 1, 1000)
        assertTrue(heatmap.columns > 0 && heatmap.rows > 0)
        var total = 0
        for (x in 0 until heatmap.columns) {
            for (y in 0 until heatmap.rows) {
                total += heatmap.getCount(x, y)
            }
        }
        assertTrue(total >= 2)

        val iter = grid.getTreeCellIterator(ctx.getWorldBounds(), 2)
        val first = iter.next()
        val jumped = iter.nextFrom(first)
        assertNotNull(jumped)
        assertTrue(jumped.compareToNoLeaf(first) >= 0)
    }

    @Test
    fun geo3dShapeFactoryPointXYZAndHelpersMatchLucene106() {
        val kFactory = Geo3dSpatialContextFactory().newSpatialContext().getShapeFactory() as Geo3dShapeFactory
        val lFactory = LuceneGeo3dSpatialContextFactory().apply {
            planetModel = LucenePlanetModel.SPHERE
        }.newSpatialContext().shapeFactory

        assertEquals(lFactory.normDist(12.5), kFactory.normDist(12.5))
        assertEquals(lFactory.normZ(0.25), kFactory.normZ(0.25))
        kFactory.verifyZ(0.25)
        lFactory.verifyZ(0.25)

        val kPt = kFactory.pointXYZ(1.0, 0.0, 0.0)
        val lPt = lFactory.pointXYZ(1.0, 0.0, 0.0)
        assertTrue(abs(lPt.x - kPt.getX()) < 1e-9)
        assertTrue(abs(lPt.y - kPt.getY()) < 1e-9)

        val kPt2 = kFactory.pointXYZ(0.0, 1.0, 0.0)
        val lPt2 = lFactory.pointXYZ(0.0, 1.0, 0.0)
        assertTrue(abs(lPt2.x - kPt2.getX()) < 1e-9)
        assertTrue(abs(lPt2.y - kPt2.getY()) < 1e-9)
    }
}
