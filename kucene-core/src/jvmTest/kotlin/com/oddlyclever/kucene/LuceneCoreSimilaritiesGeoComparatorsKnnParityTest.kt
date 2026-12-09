package com.oddlyclever.kucene

import org.apache.lucene.geo.Component2D as LComponent2D
import org.apache.lucene.geo.GeoEncodingUtils as LGeoEncodingUtils
import org.apache.lucene.geo.GeoUtils as LGeoUtils
import org.apache.lucene.geo.LatLonGeometry as LLatLonGeometry
import org.apache.lucene.geo.Line as LLine
import org.apache.lucene.geo.Polygon as LPolygon
import org.apache.lucene.geo.Rectangle as LRectangle
import org.apache.lucene.geo.XYCircle as LXYCircle
import org.apache.lucene.geo.XYEncodingUtils as LXYEncodingUtils
import org.apache.lucene.geo.XYGeometry as LXYGeometry
import org.apache.lucene.geo.XYLine as LXYLine
import org.apache.lucene.geo.XYPoint as LXYPoint
import org.apache.lucene.geo.XYRectangle as LXYRectangle
import org.apache.lucene.index.PointValues.Relation as LRelation
import org.apache.lucene.search.CollectionStatistics as LCollectionStatistics
import org.apache.lucene.search.TermStatistics as LTermStatistics
import org.apache.lucene.search.similarities.AfterEffectB as LAfterEffectB
import org.apache.lucene.search.similarities.AxiomaticF1EXP as LAxiomaticF1EXP
import org.apache.lucene.search.similarities.BasicModelIn as LBasicModelIn
import org.apache.lucene.search.similarities.ClassicSimilarity as LClassicSimilarity
import org.apache.lucene.search.similarities.DFRSimilarity as LDFRSimilarity
import org.apache.lucene.search.similarities.LMDirichletSimilarity as LLMDirichletSimilarity
import org.apache.lucene.search.similarities.LMJelinekMercerSimilarity as LLMJelinekMercerSimilarity
import org.apache.lucene.search.similarities.NormalizationH1 as LNormalizationH1
import org.apache.lucene.util.BytesRef as LBytesRef
import org.apache.lucene.util.hnsw.BlockingFloatHeap as LBlockingFloatHeap
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneCoreSimilaritiesGeoComparatorsKnnParityTest {

    @Test
    fun similaritiesAndBlockingFloatHeapMatchLucene106() {
        val kCol = CollectionStatistics("body", 100L, 95L, 1200L, 600L)
        val lCol = LCollectionStatistics("body", 100L, 95L, 1200L, 600L)
        val kTerm = TermStatistics("search", 12L, 30L)
        val lTerm = LTermStatistics(LBytesRef("search"), 12L, 30L)

        val simPairs: List<Pair<Similarity, org.apache.lucene.search.similarities.Similarity>> = listOf(
            ClassicSimilarity() to LClassicSimilarity(),
            LMDirichletSimilarity(1500f) to LLMDirichletSimilarity(1500f),
            LMJelinekMercerSimilarity(0.25f) to LLMJelinekMercerSimilarity(0.25f),
            AxiomaticF1EXP(0.25f, 0.35f) to LAxiomaticF1EXP(0.25f, 0.35f),
            DFRSimilarity(BasicModelIn, AfterEffectB, NormalizationH1(1.2f)) to LDFRSimilarity(LBasicModelIn(), LAfterEffectB(), LNormalizationH1(1.2f)),
        )
        for ((kSim, lSim) in simPairs) {
            val kScorer = kSim.scorer(1.75f, kCol, listOf(kTerm))
            val lScorer = lSim.scorer(1.75f, lCol, lTerm)
            for (norm in intArrayOf(1, 4, 16, 42)) {
                for (freq in floatArrayOf(1f, 2f, 5f)) {
                    assertEquals(lScorer.score(freq, norm.toLong()), kScorer.score(freq, norm.toLong()), 1e-6f)
                }
            }
        }

        // BlockingFloatHeap exact parity
        val kHeap = BlockingFloatHeap(3)
        val lHeap = LBlockingFloatHeap(3)
        for (v in floatArrayOf(0.2f, 0.9f, 0.5f, 0.1f, 0.7f, 0.95f)) {
            assertEquals(lHeap.offer(v), kHeap.offer(v))
            assertEquals(lHeap.peek(), kHeap.peek())
            assertEquals(lHeap.size(), kHeap.size())
        }
        while (kHeap.size() > 0) {
            assertEquals(lHeap.poll(), kHeap.poll())
        }
    }

    @Test
    fun geoAndXyUtilsMatchLucene106() {
        for ((lat, lon) in listOf(45.4215 to -75.6972, -33.8688 to 151.2093, 0.0 to 0.0)) {
            assertEquals(LGeoEncodingUtils.encodeLatitude(lat), GeoEncodingUtils.encodeLatitude(lat))
            assertEquals(LGeoEncodingUtils.encodeLatitudeCeil(lat), GeoEncodingUtils.encodeLatitudeCeil(lat))
            assertEquals(LGeoEncodingUtils.encodeLongitude(lon), GeoEncodingUtils.encodeLongitude(lon))
            assertEquals(LGeoEncodingUtils.encodeLongitudeCeil(lon), GeoEncodingUtils.encodeLongitudeCeil(lon))
            assertEquals(
                LGeoEncodingUtils.decodeLatitude(LGeoEncodingUtils.encodeLatitude(lat)),
                GeoEncodingUtils.decodeLatitude(GeoEncodingUtils.encodeLatitude(lat)),
            )
            assertEquals(
                LGeoEncodingUtils.decodeLongitude(LGeoEncodingUtils.encodeLongitude(lon)),
                GeoEncodingUtils.decodeLongitude(GeoEncodingUtils.encodeLongitude(lon)),
            )
        }

        assertEquals(LGeoUtils.distanceQuerySortKey(1234.5), GeoUtils.distanceQuerySortKey(1234.5))
        assertEquals(LGeoUtils.orient(0.0, 0.0, 2.0, 1.0, 1.0, 3.0), GeoUtils.orient(0.0, 0.0, 2.0, 1.0, 1.0, 3.0))
        assertEquals(
            LGeoUtils.lineCrossesLine(0.0, 0.0, 5.0, 5.0, 0.0, 5.0, 5.0, 0.0),
            GeoUtils.lineCrossesLine(0.0, 0.0, 5.0, 5.0, 0.0, 5.0, 5.0, 0.0),
        )
        assertEquals(
            LGeoUtils.lineOverlapLine(0.0, 0.0, 2.0, 2.0, 4.0, 4.0, 6.0, 6.0),
            GeoUtils.lineOverlapLine(0.0, 0.0, 2.0, 2.0, 4.0, 4.0, 6.0, 6.0),
        )
        assertEquals(
            LGeoUtils.lineCrossesLineWithBoundary(0.0, 0.0, 2.0, 0.0, 1.0, 0.0, 1.0, 2.0),
            GeoUtils.lineCrossesLineWithBoundary(0.0, 0.0, 2.0, 0.0, 1.0, 0.0, 1.0, 2.0),
        )

        val axisLat = LRectangle.axisLat(45.4215, 2000.0)
        val sortKey = LGeoUtils.distanceQuerySortKey(2000.0)
        val lRel = LGeoUtils.relate(45.42, 45.43, -75.70, -75.69, 45.4215, -75.6972, sortKey, axisLat)
        val kRel = GeoUtils.relate(45.42, 45.43, -75.70, -75.69, 45.4215, -75.6972, sortKey, axisLat)
        assertEquals(mapRelation(lRel), kRel)

        for (v in floatArrayOf(-123.45f, 0f, 99.875f)) {
            assertEquals(LXYEncodingUtils.encode(v), XYEncodingUtils.encode(v))
            assertEquals(LXYEncodingUtils.decode(LXYEncodingUtils.encode(v)), XYEncodingUtils.decode(XYEncodingUtils.encode(v)))
        }
        val lr = LXYRectangle.fromPointDistance(3f, 4f, 5f)
        val kr = XYRectangle.fromPointDistance(3f, 4f, 5f)
        assertEquals(lr.minX, kr.minX)
        assertEquals(lr.maxX, kr.maxX)
        assertEquals(lr.minY, kr.minY)
        assertEquals(lr.maxY, kr.maxY)

        val lTree = LLatLonGeometry.create(
            LPolygon(doubleArrayOf(0.0, 0.0, 10.0, 10.0, 0.0), doubleArrayOf(0.0, 10.0, 10.0, 0.0, 0.0)),
            LLine(doubleArrayOf(1.0, 4.0), doubleArrayOf(1.0, 4.0)),
        )
        val kTree = LatLonGeometry.create(
            Polygon(doubleArrayOf(0.0, 0.0, 10.0, 10.0, 0.0), doubleArrayOf(0.0, 10.0, 10.0, 0.0, 0.0)),
            Line(doubleArrayOf(1.0, 4.0), doubleArrayOf(1.0, 4.0)),
        )
        assertEquals(lTree.contains(5.0, 5.0), kTree.contains(5.0, 5.0))
        assertEquals(mapRelation(lTree.relate(2.0, 8.0, 2.0, 8.0)), kTree.relate(2.0, 8.0, 2.0, 8.0))

        val lXyTree = LXYGeometry.create(LXYPoint(2f, 2f), LXYCircle(0f, 0f, 5f), LXYLine(floatArrayOf(0f, 3f), floatArrayOf(0f, 3f)))
        val kXyTree = XYGeometry.create(XYPoint(2f, 2f), XYCircle(0f, 0f, 5f), XYLine(floatArrayOf(0f, 3f), floatArrayOf(0f, 3f)))
        assertEquals(lXyTree.contains(1.0, 1.0), kXyTree.contains(1.0, 1.0))
        assertEquals(lXyTree.contains(10.0, 10.0), kXyTree.contains(10.0, 10.0))

        assertEquals(LComponent2D.disjoint(0.0, 1.0, 0.0, 1.0, 2.0, 3.0, 2.0, 3.0), Component2D.disjoint(0.0, 1.0, 0.0, 1.0, 2.0, 3.0, 2.0, 3.0))
        assertEquals(LComponent2D.within(1.0, 2.0, 1.0, 2.0, 0.0, 4.0, 0.0, 4.0), Component2D.within(1.0, 2.0, 1.0, 2.0, 0.0, 4.0, 0.0, 4.0))
    }

    private fun mapRelation(rel: LRelation): ShapeDocValuesRelation = when (rel) {
        LRelation.CELL_INSIDE_QUERY -> ShapeDocValuesRelation.CELL_INSIDE_QUERY
        LRelation.CELL_CROSSES_QUERY -> ShapeDocValuesRelation.CELL_CROSSES_QUERY
        LRelation.CELL_OUTSIDE_QUERY -> ShapeDocValuesRelation.CELL_OUTSIDE_QUERY
    }
}
