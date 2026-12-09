package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoreSimilaritiesGeoComparatorsKnnTest {

    @Test
    fun tfidfSimilarityLmSimilarityAndAllAliasesWork() {
        val customTfidf = object : TFIDFSimilarity() {
            override fun tf(freq: Float): Float = freq
            override fun idf(docFreq: Long, docCount: Long): Float = 2.0f
            override fun lengthNorm(length: Int): Float = 1.0f
        }
        val stats = CollectionStatistics("body", 10, 10, 50, 20)
        val termStat = TermStatistics("hello", 3, 5)
        val scorer = customTfidf.scorer(1.5f, stats, listOf(termStat))
        assertTrue(scorer.score(2.0f, SmallFloat.intToByte4(1).toLong()) > 0f)
        val exp = customTfidf.idfExplain(stats, arrayOf(termStat))
        assertEquals(2.0, exp.value, 1e-4)

        val customModel = object : LMSimilarity.CollectionModel {
            override fun computeProbability(stats: BasicStats): Double = 0.05
            override fun getName(): String = "fixed"
        }
        val lmDir = LMDirichletSimilarity(1500f, customModel)
        assertTrue(lmDir.getName().contains("Dirichlet"))
        assertTrue(lmDir.scorer(1f, stats, listOf(termStat)).score(3f, SmallFloat.intToByte4(5).toLong()) >= 0f)

        val lmJm = LMJelinekMercerSimilarity(0.3f, customModel)
        assertTrue(lmJm.getName().contains("Jelinek-Mercer"))

        // Verify all Lucene similarity component aliases compile and instantiate cleanly
        val dfr = DFRSimilarity(BasicModelIn, AfterEffectB, NormalizationH1(1f))
        val ib = IBSimilarity(DistributionLL, LambdaDF, NormalizationH2(1f))
        val dfi = DFISimilarity(IndependenceChiSquared)
        val ax: Axiomatic = AxiomaticF1EXP(0.25f, 0.35f)
        assertEquals(0.25f, ax.s)
        assertTrue(dfr.scorer(1f, stats, listOf(termStat)).score(2f, 1L) >= 0f)
        assertTrue(ib.scorer(1f, stats, listOf(termStat)).score(2f, 1L) >= 0f)
        assertTrue(dfi.scorer(1f, stats, listOf(termStat)).score(2f, 1L) >= 0f)
        assertEquals(BasicModelG, BasicModel.G)
        assertEquals(BasicModelIF, BasicModel.IF)
        assertEquals(BasicModelIne, BasicModel.Ine)
        assertEquals(AfterEffectL, AfterEffect.L)
        assertEquals(DistributionSPL, Distribution.SPL)
        assertEquals(LambdaTTF, Lambda.TTF)
        assertEquals(NormalizationH3(800f), Normalization.H3(800f))
        assertEquals(NormalizationZ(0.30f), Normalization.Z(0.30f))
        assertEquals(IndependenceSaturated, Independence.Saturated)
        assertEquals(IndependenceStandardized, Independence.Standardized)
        assertEquals(AxiomaticF1LOG().s, 0.25f)
        assertEquals(AxiomaticF2EXP().s, 0.25f)
        assertEquals(AxiomaticF2LOG().s, 0.25f)
        assertEquals(AxiomaticF3EXP(0.25f, 2).queryLen, 2)
        assertEquals(AxiomaticF3LOG(0.25f, 2).queryLen, 2)
    }

    @Test
    fun geoAndXyGeometriesEncodingUtilsAndComponent2dWork() {
        GeoUtils.checkLatitude(45.0)
        GeoUtils.checkLongitude(-75.0)
        assertFailsWith<IllegalArgumentException> { GeoUtils.checkLatitude(91.0) }
        assertFailsWith<IllegalArgumentException> { GeoUtils.checkLongitude(181.0) }

        val sortKey = GeoUtils.distanceQuerySortKey(1000.0)
        assertTrue(SloppyMath.haversinMeters(sortKey) >= 1000.0)
        assertEquals(GeoUtils.WindingOrder.CCW, GeoUtils.WindingOrder.fromSign(GeoUtils.orient(0.0, 0.0, 1.0, 0.0, 0.0, 1.0)))
        assertTrue(GeoUtils.lineCrossesLine(0.0, 0.0, 2.0, 2.0, 0.0, 2.0, 2.0, 0.0))
        assertTrue(GeoUtils.lineOverlapLine(0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0))
        assertTrue(GeoUtils.lineCrossesLineWithBoundary(0.0, 0.0, 2.0, 0.0, 1.0, 0.0, 1.0, 2.0))

        val encLat = GeoEncodingUtils.encodeLatitude(45.4215)
        val encLon = GeoEncodingUtils.encodeLongitude(-75.6972)
        assertTrue(abs(GeoEncodingUtils.decodeLatitude(encLat) - 45.4215) < 1e-6)
        assertTrue(abs(GeoEncodingUtils.decodeLongitude(encLon) - (-75.6972)) < 1e-6)
        assertTrue(GeoEncodingUtils.encodeLatitudeCeil(45.4215) >= encLat)
        assertTrue(GeoEncodingUtils.encodeLongitudeCeil(-75.6972) >= encLon)

        val distPred = GeoEncodingUtils.createDistancePredicate(45.4215, -75.6972, 500.0)
        assertTrue(distPred.test(encLat, encLon))
        assertFalse(distPred.test(GeoEncodingUtils.encodeLatitude(0.0), GeoEncodingUtils.encodeLongitude(0.0)))

        val poly = Polygon(
            lats = doubleArrayOf(0.0, 0.0, 10.0, 10.0, 0.0),
            lons = doubleArrayOf(0.0, 10.0, 10.0, 0.0, 0.0),
        )
        val line: Line = Line(doubleArrayOf(2.0, 5.0), doubleArrayOf(2.0, 5.0))
        val rect = GeoRectangle(1.0, 8.0, 1.0, 8.0)
        val geoTree = LatLonGeometry.create(poly, rect, line)
        assertTrue(geoTree.contains(5.0, 5.0))
        assertTrue(GeoEncodingUtils.createComponentPredicate(geoTree).test(GeoEncodingUtils.encodeLatitude(5.0), GeoEncodingUtils.encodeLongitude(5.0)))
        assertEquals(ShapeDocValuesRelation.CELL_INSIDE_QUERY, GeoUtils.relate(45.421, 45.422, -75.698, -75.697, 45.4215, -75.6972, GeoUtils.distanceQuerySortKey(5000.0), 45.4215))

        // XY encoding + geometries
        val xyEnc = XYEncodingUtils.encode(12.5f)
        assertEquals(12.5f, XYEncodingUtils.decode(xyEnc))
        assertEquals(listOf(1.0, 2.0), XYEncodingUtils.floatArrayToDoubleArray(floatArrayOf(1f, 2f)).toList())

        val pt = XYPoint(5f, 5f)
        val circle = XYCircle(5f, 5f, 3f)
        val xyRect = XYRectangle.fromPointDistance(5f, 5f, 3f)
        val xyLine = XYLine(floatArrayOf(0f, 10f), floatArrayOf(0f, 10f))
        assertEquals(5f, pt.getX())
        assertEquals(3f, circle.getRadius())
        assertTrue(xyRect.minX <= 2f && xyRect.maxX >= 8f)
        assertEquals(2, xyLine.numPoints())

        val xyTree = XYGeometry.create(circle, xyRect, pt, xyLine)
        assertTrue(xyTree.contains(5.0, 5.0))
        assertTrue(Component2D.containsPoint(5.0, 5.0, 0.0, 10.0, 0.0, 10.0))
        assertTrue(Component2D.pointInTriangle(0.0, 10.0, 0.0, 10.0, 1.0, 1.0, 0.0, 0.0, 10.0, 0.0, 0.0, 10.0))
        assertTrue(Component2D.disjoint(0.0, 1.0, 0.0, 1.0, 2.0, 3.0, 2.0, 3.0))
        assertTrue(Component2D.within(1.0, 2.0, 1.0, 2.0, 0.0, 5.0, 0.0, 5.0))
    }

    @Test
    fun numericComparatorsTermOrdValAndKnnManagersWork() {
        val idx = InMemoryIndex(StandardAnalyzer)
        idx.addDocument(Document.of(StringField("id", "d1"), NumericDocValuesField("scoreInt", 30), NumericDocValuesField("scoreFlt", 1.5f.toRawBits().toLong()), SortedDocValuesField("tag", "zeta")))
        idx.addDocument(Document.of(StringField("id", "d2"), NumericDocValuesField("scoreInt", 10), NumericDocValuesField("scoreFlt", 0.5f.toRawBits().toLong()), SortedDocValuesField("tag", "alpha")))
        idx.addDocument(Document.of(StringField("id", "d3"))) // missing values
        val reader = idx.asReader()
        val leaf = reader.leaves().single()

        val intCmp = IntComparator(2, "scoreInt", missingValue = 99)
        intCmp.setSingleSort()
        intCmp.disableSkipping()
        val intLeaf = intCmp.getLeafComparator(leaf)
        intLeaf.copy(0, 0)
        intLeaf.copy(1, 1)
        assertEquals(30, intCmp.value(0))
        assertEquals(10, intCmp.value(1))
        assertTrue(intCmp.compare(0, 1) > 0)
        intLeaf.copy(0, 2)
        assertEquals(99, intCmp.value(0))

        val fltCmp = FloatComparator(2, "scoreFlt", missingValue = -1.0f)
        val fltLeaf = fltCmp.getLeafComparator(leaf)
        fltLeaf.copy(0, 0)
        fltLeaf.copy(1, 1)
        assertTrue(fltCmp.compare(0, 1) > 0)
        fltLeaf.copy(0, 2)
        assertEquals(-1.0f, fltCmp.value(0))

        val ordCmp = TermOrdValComparator(2, "tag", sortMissingLast = true)
        ordCmp.setSingleSort()
        ordCmp.disableSkipping()
        val ordLeaf = ordCmp.getLeafComparator(leaf)
        ordLeaf.copy(0, 0)
        ordLeaf.copy(1, 1)
        assertTrue(ordCmp.compare(0, 1) > 0) // "zeta" > "alpha"
        ordLeaf.copy(0, 2)
        assertTrue(ordCmp.compare(0, 1) > 0) // null sorts last

        // BlockingFloatHeap + MultiLeafKnnCollector + TopKnnCollectorManager
        val heap = BlockingFloatHeap(2)
        assertEquals(Float.NEGATIVE_INFINITY, heap.peek())
        assertEquals(0.4f, heap.offer(0.4f), 1e-6f)
        assertEquals(0.4f, heap.offer(0.8f), 1e-6f)
        assertEquals(0.6f, heap.offer(0.6f), 1e-6f)
        assertEquals(2, heap.size())
        assertEquals(0.6f, heap.poll(), 1e-6f)
        assertEquals(0.8f, heap.poll(), 1e-6f)

        val sharedHeap = BlockingFloatHeap(2)
        val sub = TopKnnCollector(2, 100)
        val mlc = MultiLeafKnnCollector(2, sharedHeap, sub)
        assertTrue(mlc.collect(0, 0.5f))
        assertTrue(mlc.collect(1, 0.9f))
        assertEquals(0.5f, mlc.minCompetitiveSimilarity())
        assertEquals(2, mlc.topDocs().scoreDocs.size)

        val searcher = IndexSearcher(reader)
        val mgr = TopKnnCollectorManager(2, searcher)
        assertFalse(mgr.isOptimistic()) // single leaf
        val leafCollector = mgr.newCollector(50, null, leaf)
        assertEquals(2, leafCollector.k())
    }
}
