package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DimRange
import com.oddlyclever.kucene.DoubleFacetSet
import com.oddlyclever.kucene.DoubleRangeOnRange
import com.oddlyclever.kucene.DoubleRangeOnRangeFacetCounts
import com.oddlyclever.kucene.ExactFacetSetMatcher
import com.oddlyclever.kucene.FacetSetDecoder
import com.oddlyclever.kucene.FacetSetsField
import com.oddlyclever.kucene.FloatFacetSet
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.IntFacetSet
import com.oddlyclever.kucene.LabelAndValue
import com.oddlyclever.kucene.LongFacetSet
import com.oddlyclever.kucene.LongRangeOnRange
import com.oddlyclever.kucene.LongRangeOnRangeFacetCounts
import com.oddlyclever.kucene.MatchingFacetSetsCounts
import com.oddlyclever.kucene.RandomSamplingFacetsCollector
import com.oddlyclever.kucene.RangeFacetSetMatcher
import com.oddlyclever.kucene.RangeRelation
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleRangeDocValuesField
import org.apache.lucene.document.Field
import org.apache.lucene.document.LongRangeDocValuesField
import org.apache.lucene.document.RangeFieldQuery.QueryType
import org.apache.lucene.document.StringField
import org.apache.lucene.facet.FacetsCollector
import org.apache.lucene.facet.FacetsCollectorManager
import org.apache.lucene.facet.RandomSamplingFacetsCollector as LuceneRandomSamplingCollector
import org.apache.lucene.facet.facetset.DimRange as LuceneDimRange
import org.apache.lucene.facet.facetset.DoubleFacetSet as LuceneDoubleFacetSet
import org.apache.lucene.facet.facetset.ExactFacetSetMatcher as LuceneExactFacetSetMatcher
import org.apache.lucene.facet.facetset.FacetSetDecoder as LuceneFacetSetDecoder
import org.apache.lucene.facet.facetset.FacetSetsField as LuceneFacetSetsField
import org.apache.lucene.facet.facetset.FloatFacetSet as LuceneFloatFacetSet
import org.apache.lucene.facet.facetset.IntFacetSet as LuceneIntFacetSet
import org.apache.lucene.facet.facetset.LongFacetSet as LuceneLongFacetSet
import org.apache.lucene.facet.facetset.MatchingFacetSetsCounts as LuceneMatchingFacetSetsCounts
import org.apache.lucene.facet.facetset.RangeFacetSetMatcher as LuceneRangeFacetSetMatcher
import org.apache.lucene.facet.rangeonrange.DoubleRange as LuceneRorDoubleRange
import org.apache.lucene.facet.rangeonrange.DoubleRangeOnRangeFacetCounts as LuceneDoubleRangeOnRangeFacetCounts
import org.apache.lucene.facet.rangeonrange.LongRange as LuceneRorLongRange
import org.apache.lucene.facet.rangeonrange.LongRangeOnRangeFacetCounts as LuceneLongRangeOnRangeFacetCounts
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.DocIdSetIterator
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneFacetSetsAndRangeOnRangeParityTest {
    private fun copyToByteArrayDir(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) {
            lucene.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return dir
    }

    @Test
    fun facetSetsAndRangeOnRangeMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(20)).use { w ->
            for (i in 0 until 60) {
                w.addDocument(Document().apply {
                    add(StringField("id", "$i", Field.Store.YES))
                    if (i % 3 != 0) add(StringField("flag", "even3", Field.Store.NO))
                    add(StringField("fast", if (i % 2 == 0) "yes" else "no", Field.Store.NO))
                    if (i % 7 != 0) {
                        add(
                            LuceneFacetSetsField.create(
                                "ints",
                                LuceneIntFacetSet(i % 5, (i * 3) % 11),
                                LuceneIntFacetSet((i + 1) % 5, 10),
                            ),
                        )
                        add(
                            LuceneFacetSetsField.create(
                                "longs",
                                LuceneLongFacetSet((i * 10L) % 70L, i.toLong()),
                            ),
                        )
                        add(
                            LuceneFacetSetsField.create(
                                "floats",
                                LuceneFloatFacetSet((i % 9) - 3.5f, i * 0.25f),
                            ),
                        )
                        add(
                            LuceneFacetSetsField.create(
                                "doubles",
                                LuceneDoubleFacetSet((i % 6) - 2.0, i * 0.5),
                            ),
                        )
                    }
                    if (i % 5 != 0) {
                        val lo = (i * 2L) % 40L
                        val hi = lo + 5L + (i % 7L)
                        add(LongRangeDocValuesField("lr", longArrayOf(lo), longArrayOf(hi)))
                        add(DoubleRangeDocValuesField("dr", doubleArrayOf(lo * 0.5), doubleArrayOf(hi * 0.5)))
                        add(LongRangeDocValuesField("lr2d", longArrayOf(lo, (i % 10).toLong()), longArrayOf(hi, (i % 10) + 4L)))
                    }
                })
                if (i == 29) w.commit()
            }
            w.deleteDocuments(Term("id", "4"), Term("id", "19"), Term("id", "44"))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ks = IndexSearcher(kr)

                val lFc = ls.search(LuceneTermQuery(Term("flag", "even3")), FacetsCollectorManager())
                val kHits = ks.search(TermQuery("flag", "even3"), 100).scoreDocs.map { it.docId }
                val lFast = LuceneTermQuery(Term("fast", "yes"))
                val kFast = TermQuery("fast", "yes")

                // 1. MatchingFacetSetsCounts across Int / Long / Float / Double (with & without fastMatchQuery)
                for (useFast in listOf(false, true)) {
                    val lInt = LuceneMatchingFacetSetsCounts(
                        "ints",
                        lFc,
                        LuceneFacetSetDecoder::decodeInts,
                        if (useFast) lFast else null,
                        LuceneExactFacetSetMatcher("exact_1_10", LuceneIntFacetSet(1, 10)),
                        LuceneRangeFacetSetMatcher(
                            "box",
                            LuceneDimRange.fromLongs(1L, true, 4L, false),
                            LuceneDimRange.fromLongs(2L, true, 9L, true),
                        ),
                    )
                    val kInt = MatchingFacetSetsCounts(
                        field = "ints",
                        reader = kr,
                        facetSetDecoder = FacetSetDecoder.decodeInts,
                        matchingDocs = kHits,
                        fastMatchQuery = if (useFast) kFast else null,
                        matchers = listOf(
                            ExactFacetSetMatcher("exact_1_10", IntFacetSet(1, 10)),
                            RangeFacetSetMatcher(
                                "box",
                                DimRange.fromLongs(1L, true, 4L, false),
                                DimRange.fromLongs(2L, true, 9L, true),
                            ),
                        ),
                    )
                    val eAll = lInt.getAllChildren("ints")
                    val gAll = kInt.allChildren("ints")
                    assertEquals(eAll.value.toInt(), gAll.value, "ints all value fast=$useFast")
                    assertEquals(
                        eAll.labelValues.map { LabelAndValue(it.label, it.value.toInt()) },
                        gAll.labelValues,
                        "ints all labels fast=$useFast",
                    )
                    val eTop = lInt.getTopChildren(5, "ints")
                    val gTop = kInt.topChildren(5, "ints")
                    assertEquals(eTop.value.toInt(), gTop.value)
                    assertEquals(eTop.childCount, gTop.childCount)
                    assertEquals(eTop.labelValues.map { LabelAndValue(it.label, it.value.toInt()) }, gTop.labelValues)
                }

                val lFloat = LuceneMatchingFacetSetsCounts(
                    "floats",
                    lFc,
                    LuceneFacetSetDecoder::decodeInts,
                    LuceneRangeFacetSetMatcher(
                        "fbox",
                        LuceneDimRange.fromFloats(-2.5f, false, 2.5f, true),
                        LuceneDimRange.fromFloats(1.0f, true, 12.0f, false),
                    ),
                    LuceneExactFacetSetMatcher("fexact", LuceneFloatFacetSet(-2.5f, 0.25f)),
                )
                val kFloat = MatchingFacetSetsCounts(
                    "floats",
                    kr,
                    FacetSetDecoder.decodeInts,
                    kHits,
                    null,
                    listOf(
                        RangeFacetSetMatcher(
                            "fbox",
                            DimRange.fromFloats(-2.5f, false, 2.5f, true),
                            DimRange.fromFloats(1.0f, true, 12.0f, false),
                        ),
                        ExactFacetSetMatcher("fexact", FloatFacetSet(-2.5f, 0.25f)),
                    ),
                )
                assertEquals(lFloat.getAllChildren("floats").value.toInt(), kFloat.allChildren("floats").value)
                assertEquals(
                    lFloat.getAllChildren("floats").labelValues.map { LabelAndValue(it.label, it.value.toInt()) },
                    kFloat.allChildren("floats").labelValues,
                )

                val lDouble = LuceneMatchingFacetSetsCounts(
                    "doubles",
                    lFc,
                    LuceneFacetSetDecoder::decodeLongs,
                    LuceneRangeFacetSetMatcher(
                        "dbox",
                        LuceneDimRange.fromDoubles(-1.0, true, 3.0, false),
                        LuceneDimRange.fromDoubles(2.0, true, 25.0, true),
                    ),
                )
                val kDouble = MatchingFacetSetsCounts(
                    "doubles",
                    kr,
                    FacetSetDecoder.decodeLongs,
                    kHits,
                    null,
                    listOf(
                        RangeFacetSetMatcher(
                            "dbox",
                            DimRange.fromDoubles(-1.0, true, 3.0, false),
                            DimRange.fromDoubles(2.0, true, 25.0, true),
                        ),
                    ),
                )
                assertEquals(lDouble.getTopChildren(5, "doubles").value.toInt(), kDouble.topChildren(5, "doubles").value)
                assertEquals(
                    lDouble.getTopChildren(5, "doubles").labelValues.map { LabelAndValue(it.label, it.value.toInt()) },
                    kDouble.topChildren(5, "doubles").labelValues,
                )

                val lLong = LuceneMatchingFacetSetsCounts(
                    "longs",
                    lFc,
                    LuceneFacetSetDecoder::decodeLongs,
                    LuceneExactFacetSetMatcher("lexact", LuceneLongFacetSet(10L, 1L)),
                    LuceneRangeFacetSetMatcher("lrange", LuceneDimRange.fromLongs(0L, true, 40L, false), LuceneDimRange.fromLongs(5L, true, 45L, true)),
                )
                val kLong = MatchingFacetSetsCounts(
                    "longs",
                    kr,
                    FacetSetDecoder.decodeLongs,
                    kHits,
                    null,
                    listOf(
                        ExactFacetSetMatcher("lexact", LongFacetSet(10L, 1L)),
                        RangeFacetSetMatcher("lrange", DimRange.fromLongs(0L, true, 40L, false), DimRange.fromLongs(5L, true, 45L, true)),
                    ),
                )
                assertEquals(
                    lLong.getAllChildren("longs").labelValues.map { LabelAndValue(it.label, it.value.toInt()) },
                    kLong.allChildren("longs").labelValues,
                )

                // 2. LongRangeOnRangeFacetCounts & DoubleRangeOnRangeFacetCounts across all 4 QueryTypes
                val relations = listOf(
                    QueryType.INTERSECTS to RangeRelation.Intersects,
                    QueryType.WITHIN to RangeRelation.Within,
                    QueryType.CONTAINS to RangeRelation.Contains,
                    QueryType.CROSSES to RangeRelation.Crosses,
                )
                for ((lType, kType) in relations) {
                    val lRor = LuceneLongRangeOnRangeFacetCounts(
                        "lr",
                        lFc,
                        lType,
                        LuceneRorLongRange("r1", 10L, true, 25L, false),
                        LuceneRorLongRange("r2", 0L, true, 15L, true),
                        LuceneRorLongRange("empty", 999L, true, 1000L, true),
                    )
                    val kRor = LongRangeOnRangeFacetCounts(
                        "lr",
                        kr,
                        kType,
                        listOf(
                            LongRangeOnRange("r1", 10L, true, 25L, false),
                            LongRangeOnRange("r2", 0L, true, 15L, true),
                            LongRangeOnRange("empty", 999L, true, 1000L, true),
                        ),
                        kHits,
                    )
                    assertEquals(lRor.getAllChildren("lr").value.toInt(), kRor.allChildren("lr").value, "lr $kType total")
                    assertEquals(
                        lRor.getAllChildren("lr").labelValues.map { LabelAndValue(it.label, it.value.toInt()) },
                        kRor.allChildren("lr").labelValues,
                        "lr $kType all",
                    )
                    assertEquals(
                        lRor.getTopChildren(5, "lr").labelValues.map { LabelAndValue(it.label, it.value.toInt()) },
                        kRor.topChildren(5, "lr").labelValues,
                        "lr $kType top",
                    )

                    val lDor = LuceneDoubleRangeOnRangeFacetCounts(
                        "dr",
                        lFc,
                        lType,
                        lFast,
                        LuceneRorDoubleRange("d1", 4.0, true, 12.5, true),
                        LuceneRorDoubleRange("d2", 0.0, false, 8.0, false),
                    )
                    val kDor = DoubleRangeOnRangeFacetCounts(
                        "dr",
                        kr,
                        kType,
                        listOf(
                            DoubleRangeOnRange("d1", 4.0, true, 12.5, true),
                            DoubleRangeOnRange("d2", 0.0, false, 8.0, false),
                        ),
                        kHits,
                        kFast,
                    )
                    assertEquals(lDor.getAllChildren("dr").value.toInt(), kDor.allChildren("dr").value, "dr $kType total")
                    assertEquals(
                        lDor.getAllChildren("dr").labelValues.map { LabelAndValue(it.label, it.value.toInt()) },
                        kDor.allChildren("dr").labelValues,
                        "dr $kType all",
                    )
                }

                // 2D RangeOnRange parity
                val l2d = LuceneLongRangeOnRangeFacetCounts(
                    "lr2d",
                    lFc,
                    QueryType.INTERSECTS,
                    LuceneRorLongRange("2dbox", longArrayOf(8L, 2L), longArrayOf(22L, 8L)),
                )
                val k2d = LongRangeOnRangeFacetCounts(
                    "lr2d",
                    kr,
                    RangeRelation.Intersects,
                    listOf(LongRangeOnRange("2dbox", longArrayOf(8L, 2L), longArrayOf(22L, 8L))),
                    kHits,
                )
                assertEquals(l2d.getTopChildren(5, "lr2d").value.toInt(), k2d.topChildren(5, "lr2d").value)
                assertEquals(
                    l2d.getTopChildren(5, "lr2d").labelValues.map { LabelAndValue(it.label, it.value.toInt()) },
                    k2d.topChildren(5, "lr2d").labelValues,
                )
            }
        }
    }

    @Test
    fun randomSamplingCollectorMatchesLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(25)).use { w ->
            for (i in 0 until 90) {
                w.addDocument(Document().apply {
                    add(StringField("id", "$i", Field.Store.YES))
                })
                if (i == 44) w.commit()
            }
            w.deleteDocuments(Term("id", "12"), Term("id", "67"))
            w.commit()
        }
        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ks = IndexSearcher(kr)

                @Suppress("DEPRECATION")
                val lCollector = LuceneRandomSamplingCollector(18, 987654321L)
                @Suppress("DEPRECATION")
                ls.search(LuceneMatchAllDocsQuery(), lCollector)
                val expectedSampled = LinkedHashSet<Int>()
                for (md in lCollector.matchingDocs) {
                    val base = md.context().docBase
                    val it = md.bits().iterator()
                    var doc = it.nextDoc()
                    while (doc != DocIdSetIterator.NO_MORE_DOCS) {
                        expectedSampled.add(base + doc)
                        doc = it.nextDoc()
                    }
                }

                val kCollector = RandomSamplingFacetsCollector(sampleSize = 18, seed = 987654321L)
                val kSampled = kCollector.sample(ks, com.oddlyclever.kucene.MatchAllDocsQuery)
                assertEquals(expectedSampled, kSampled)
                assertTrue(abs(lCollector.samplingRate - kCollector.samplingRate) < 1e-12)
            }
        }
    }
}
