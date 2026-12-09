package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BlockGroupingSearch
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.DoubleRangeFactory
import com.oddlyclever.kucene.DoubleRangeGroup
import com.oddlyclever.kucene.DoubleRangeGroupSelector
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.GroupingSearch
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LongRangeFactory
import com.oddlyclever.kucene.LongRangeGroup
import com.oddlyclever.kucene.LongRangeGroupSelector
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.TermGroupSelector
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TypedGroupingSearch
import com.oddlyclever.kucene.ValueSourceGroupSelector
import com.oddlyclever.kucene.collectDistinctValues
import com.oddlyclever.kucene.collectTermGroupFacets
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.function.ValueSource
import org.apache.lucene.queries.function.valuesource.DoubleFieldSource
import org.apache.lucene.search.BooleanClause as LuceneClause
import org.apache.lucene.search.BooleanQuery as LuceneBoolean
import org.apache.lucene.search.DoubleValuesSource as LuceneDoubleValuesSource
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.LongValuesSource as LuceneLongValuesSource
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.ScoreMode
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.grouping.AllGroupHeadsCollectorManager
import org.apache.lucene.search.grouping.AllGroupsCollector
import org.apache.lucene.search.grouping.BlockGroupingCollector
import org.apache.lucene.search.grouping.DistinctValuesCollector
import org.apache.lucene.search.grouping.DoubleRangeFactory as LuceneDoubleRangeFactory
import org.apache.lucene.search.grouping.DoubleRangeGroupSelector as LuceneDoubleRangeGroupSelector
import org.apache.lucene.search.grouping.FirstPassGroupingCollector
import org.apache.lucene.search.grouping.LongRangeFactory as LuceneLongRangeFactory
import org.apache.lucene.search.grouping.LongRangeGroupSelector as LuceneLongRangeGroupSelector
import org.apache.lucene.search.grouping.TermGroupFacetCollectorManager
import org.apache.lucene.search.grouping.TermGroupSelector as LuceneTermGroupSelector
import org.apache.lucene.search.grouping.TopGroupsCollector
import org.apache.lucene.search.grouping.ValueSourceGroupSelector as LuceneValueSourceGroupSelector
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneExtendedGroupingParityTest {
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
    fun rangeAndValueSourceGroupingMatchLucene() {
        val random = Random(42)
        val words = listOf("alpha", "beta", "gamma", "delta")
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(80)).use { w ->
            for (i in 0 until 240) {
                w.addDocument(Document().apply {
                    add(StringField("id", "$i", Field.Store.YES))
                    add(TextField("body", "${words[i % words.size]} ${words[random.nextInt(words.size)]}", Field.Store.NO))
                    add(SortedDocValuesField("category", BytesRef("cat${i % 6}")))
                    add(NumericDocValuesField("price", (i * 17L) % 250L))
                    add(DoubleDocValuesField("rating", ((i % 20) - 3) * 0.5))
                })
                if (i == 119) w.commit()
            }
            w.commit()
        }
        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                fun lid(doc: Int) = lr.storedFields().document(doc).get("id")
                fun kid(doc: Int) = ks.storedDocument(doc).fields.first { it.name == "id" }.value

                val kQuery = TermQuery("body", "alpha")
                val lQuery = LuceneTermQuery(Term("body", "alpha"))

                // 1. LongRangeGroupSelector
                val kLongSelector = LongRangeGroupSelector("price", LongRangeFactory(50L, 50L, 200L))
                val lLongSelector = LuceneLongRangeGroupSelector(
                    LuceneLongValuesSource.fromLongField("price"),
                    LuceneLongRangeFactory(50L, 50L, 200L),
                )
                val lLongFirst = FirstPassGroupingCollector(lLongSelector, LuceneSort.RELEVANCE, 10)
                ls.search(lQuery, lLongFirst)
                val lLongSearchGroups = lLongFirst.getTopGroups(0)!!
                val lLongSecond = TopGroupsCollector(lLongSelector, lLongSearchGroups, LuceneSort.RELEVANCE, LuceneSort(LuceneSortField("price", LuceneSortField.Type.LONG)), 4, true)
                ls.search(lQuery, lLongSecond)
                val expectedLong = lLongSecond.getTopGroups(0)!!

                val kLongResult = TypedGroupingSearch(kLongSelector).apply {
                    groupDocsLimit = 4
                    sortWithinGroup = Sort(listOf(SortField.Numeric("price")))
                }.search(ks, kQuery, 0, 10)

                assertEquals(expectedLong.totalHitCount, kLongResult.totalHitCount)
                assertEquals(expectedLong.totalGroupedHitCount, kLongResult.totalGroupedHitCount)
                assertEquals(
                    expectedLong.groups.map { it.groupValue()?.let { r -> LongRangeGroup(r.min, r.max) } },
                    kLongResult.groups.map { it.groupValue },
                )
                for ((e, g) in expectedLong.groups.zip(kLongResult.groups)) {
                    assertEquals(e.scoreDocs().map { lid(it.doc) }, g.scoreDocs.map { kid(it.docId) })
                }

                // 2. DoubleRangeGroupSelector
                val kDoubleSelector = DoubleRangeGroupSelector("rating", DoubleRangeFactory(0.0, 2.5, 5.0))
                val lDoubleSelector = LuceneDoubleRangeGroupSelector(
                    LuceneDoubleValuesSource.fromDoubleField("rating"),
                    LuceneDoubleRangeFactory(0.0, 2.5, 5.0),
                )
                val lDoubleFirst = FirstPassGroupingCollector(lDoubleSelector, LuceneSort.RELEVANCE, 10)
                ls.search(lQuery, lDoubleFirst)
                val lDoubleSecond = TopGroupsCollector(
                    lDoubleSelector,
                    lDoubleFirst.getTopGroups(0)!!,
                    LuceneSort.RELEVANCE,
                    LuceneSort(LuceneSortField("rating", LuceneSortField.Type.DOUBLE, true)),
                    4,
                    true,
                )
                ls.search(lQuery, lDoubleSecond)
                val expectedDouble = lDoubleSecond.getTopGroups(0)!!

                val kDoubleResult = TypedGroupingSearch(kDoubleSelector).apply {
                    groupDocsLimit = 4
                    sortWithinGroup = Sort(listOf(SortField.DoubleField("rating", reverse = true)))
                }.search(ks, kQuery, 0, 10)

                assertEquals(expectedDouble.totalHitCount, kDoubleResult.totalHitCount)
                assertEquals(
                    expectedDouble.groups.map { it.groupValue()?.let { r -> DoubleRangeGroup(r.min, r.max) } },
                    kDoubleResult.groups.map { it.groupValue },
                )
                for ((e, g) in expectedDouble.groups.zip(kDoubleResult.groups)) {
                    assertEquals(e.scoreDocs().map { lid(it.doc) }, g.scoreDocs.map { kid(it.docId) })
                }

                // 3. ValueSourceGroupSelector
                val lVsContext = ValueSource.newContext(ls)
                val lVsSelector = LuceneValueSourceGroupSelector(DoubleFieldSource("rating"), lVsContext)
                val lVsFirst = FirstPassGroupingCollector(lVsSelector, LuceneSort.RELEVANCE, 20)
                ls.search(lQuery, lVsFirst)
                val lVsSecond = TopGroupsCollector(
                    lVsSelector,
                    lVsFirst.getTopGroups(0)!!,
                    LuceneSort.RELEVANCE,
                    LuceneSort(LuceneSortField("price", LuceneSortField.Type.LONG)),
                    5,
                    true,
                )
                ls.search(lQuery, lVsSecond)
                val expectedVs = lVsSecond.getTopGroups(0)!!

                val kVsSelector = ValueSourceGroupSelector(DoubleValuesSource.fromDoubleField("rating"))
                val kVsResult = TypedGroupingSearch(kVsSelector).apply {
                    groupDocsLimit = 5
                    sortWithinGroup = Sort(listOf(SortField.Numeric("price")))
                }.search(ks, kQuery, 0, 20)
                assertEquals(expectedVs.totalHitCount, kVsResult.totalHitCount)
                assertEquals(expectedVs.groups.size, kVsResult.groups.size)
                assertEquals(
                    expectedVs.groups.map { (it.groupValue()?.toObject() as? Number)?.toDouble() },
                    kVsResult.groups.map { it.groupValue },
                )
                for ((e, g) in expectedVs.groups.zip(kVsResult.groups)) {
                    assertEquals(e.scoreDocs().map { lid(it.doc) }, g.scoreDocs.map { kid(it.docId) })
                }

                // 4. AllGroupsCollector & AllGroupHeadsCollector
                val lAllTerm = AllGroupsCollector(LuceneTermGroupSelector("category"))
                ls.search(lQuery, lAllTerm)
                val kAllTerm = GroupingSearch("category").collectAllGroups(ks, kQuery)
                assertEquals(lAllTerm.groups.map { it?.utf8ToString() }.toSet(), kAllTerm)

                val lHeads = ls.search(
                    lQuery,
                    AllGroupHeadsCollectorManager(
                        { LuceneTermGroupSelector("category") },
                        LuceneSort(LuceneSortField("price", LuceneSortField.Type.LONG, true)),
                    ),
                )
                val kHeads = GroupingSearch("category").apply {
                    sortWithinGroup = Sort(listOf(SortField.Numeric("price", reverse = true)))
                }.collectAllGroupHeads(ks, kQuery)
                assertEquals(
                    lHeads.retrieveGroupHeads().map { lid(it) }.toSet(),
                    kHeads.map { kid(it) }.toSet(),
                )
            }
        }
    }

    @Test
    fun distinctValuesAndTermGroupFacetsMatchLucene() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(50)).use { w ->
            val tags = listOf("a_one", "a_two", "b_one", "b_two", "z_unused")
            for (i in 0 until 120) {
                w.addDocument(Document().apply {
                    add(StringField("id", "$i", Field.Store.YES))
                    if (i % 11 != 0) add(SortedDocValuesField("group", BytesRef("g${i % 8}")))
                    add(SortedDocValuesField("singleTag", BytesRef(tags[i % 4])))
                    add(SortedSetDocValuesField("multiTag", BytesRef(tags[i % 4])))
                    add(SortedSetDocValuesField("multiTag", BytesRef(tags[(i + 1) % 4])))
                    add(NumericDocValuesField("tier", (i % 3).toLong()))
                    if (i % 2 == 0) add(StringField("filter", "even", Field.Store.NO))
                })
                if (i == 59) w.commit()
            }
            w.commit()
        }
        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                val lQuery = LuceneTermQuery(Term("filter", "even"))
                val kQuery = TermQuery("filter", "even")

                // DistinctValuesCollector parity
                val lGroupSel = LuceneTermGroupSelector("group")
                val lFirst = FirstPassGroupingCollector(lGroupSel, LuceneSort.RELEVANCE, 10)
                ls.search(lQuery, lFirst)
                val lTopGroups = lFirst.getTopGroups(0)!!
                val lDistinct = DistinctValuesCollector(
                    lGroupSel,
                    lTopGroups,
                    LuceneTermGroupSelector("singleTag"),
                )
                ls.search(lQuery, lDistinct)
                val expectedDistinct = lDistinct.groups.associate { g ->
                    g.groupValue?.utf8ToString() to g.uniqueValues.map { it?.utf8ToString() }.toSet()
                }

                val kGroupSel = TermGroupSelector("group")
                val kTopGroups = TypedGroupingSearch(kGroupSel).search(ks, kQuery, 0, 10)
                val kDistinct = collectDistinctValues(
                    searcher = ks,
                    query = kQuery,
                    groupSelector = kGroupSel,
                    valueSelector = TermGroupSelector("singleTag"),
                    groups = kTopGroups.groups.map { it.groupValue },
                ).associate { it.groupValue to it.uniqueValues }
                assertEquals(expectedDistinct, kDistinct)

                // TermGroupFacetCollectorManager parity (single-valued and multi-valued, prefix, minCount, orderByCount)
                for (multivalued in listOf(false, true)) {
                    val facetField = if (multivalued) "multiTag" else "singleTag"
                    for (prefix in listOf(null, "a_")) {
                        for (minCount in listOf(1, 0)) {
                            for (orderByCount in listOf(true, false)) {
                                val manager = TermGroupFacetCollectorManager(
                                    "group",
                                    facetField,
                                    multivalued,
                                    prefix?.let { BytesRef(it) },
                                    20,
                                    minCount,
                                    orderByCount,
                                )
                                val expected = ls.search(lQuery, manager)
                                val got = collectTermGroupFacets(
                                    searcher = ks,
                                    query = kQuery,
                                    groupField = "group",
                                    facetField = facetField,
                                    facetFieldMultivalued = multivalued,
                                    facetPrefix = prefix,
                                    size = 20,
                                    minCount = minCount,
                                    orderByCount = orderByCount,
                                )
                                val label = "mv=$multivalued prefix=$prefix min=$minCount order=$orderByCount"
                                assertEquals(expected.totalCount, got.totalCount, "$label totalCount")
                                assertEquals(expected.totalMissingCount, got.totalMissingCount, "$label totalMissingCount")
                                val expectedEntries = expected.getFacetEntries(0, 20).map { it.value().utf8ToString() to it.count() }
                                val gotEntries = got.getFacetEntries(0, 20).map { it.value to it.count }
                                assertEquals(expectedEntries, gotEntries, "$label entries")
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun blockGroupingMatchesLucene() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun addBlock(brand: String, rank: Long, items: List<Pair<String, Long>>) {
                val block = mutableListOf<Document>()
                for ((sku, price) in items) {
                    block += Document().apply {
                        add(StringField("id", sku, Field.Store.YES))
                        add(StringField("role", "child", Field.Store.YES))
                        add(TextField("title", "shoes $brand", Field.Store.NO))
                        add(NumericDocValuesField("price", price))
                        add(NumericDocValuesField("rank", rank))
                    }
                }
                block += Document().apply {
                    add(StringField("id", "parent_$brand", Field.Store.YES))
                    add(StringField("role", "parent", Field.Store.YES))
                }
                w.addDocuments(block)
            }
            addBlock("acme", 30L, listOf("s1" to 40L, "s2" to 15L))
            addBlock("globex", 10L, listOf("s3" to 25L, "s4" to 5L, "s5" to 60L))
            w.commit()
            addBlock("initech", 20L, listOf("s6" to 50L))
            w.deleteDocuments(Term("id", "s3"))
            w.commit()
        }
        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                fun lid(doc: Int) = lr.storedFields().document(doc).get("id")
                fun kid(doc: Int) = ks.storedDocument(doc).fields.first { it.name == "id" }.value

                val lParents = ls.createWeight(ls.rewrite(LuceneTermQuery(Term("role", "parent"))), ScoreMode.COMPLETE_NO_SCORES, 1f)
                val lCollector = BlockGroupingCollector(
                    LuceneSort(LuceneSortField("rank", LuceneSortField.Type.LONG)),
                    10,
                    true,
                    lParents,
                )
                val lChildQuery = LuceneTermQuery(Term("title", "shoes"))
                ls.search(lChildQuery, lCollector)
                val expected = lCollector.getTopGroups(
                    LuceneSort(LuceneSortField("price", LuceneSortField.Type.LONG)),
                    0,
                    0,
                    5,
                )!!

                val kBlock = BlockGroupingSearch(
                    parentsFilter = TermQuery("role", "parent"),
                    groupSort = Sort(listOf(SortField.Numeric("rank"))),
                    sortWithinGroup = Sort(listOf(SortField.Numeric("price"))),
                )
                val got = kBlock.search(ks, TermQuery("title", "shoes"), groupOffset = 0, groupLimit = 10, maxDocsPerGroup = 5)

                assertEquals(expected.totalHitCount, got.totalHitCount)
                assertEquals(expected.totalGroupedHitCount, got.totalGroupedHitCount)
                assertEquals(expected.groups.size, got.groups.size)
                for ((e, g) in expected.groups.zip(got.groups)) {
                    assertEquals(e.totalHits().value().toInt(), g.totalHits)
                    assertEquals(e.scoreDocs().map { lid(it.doc) }, g.scoreDocs.map { kid(it.docId) })
                    assertTrue(abs(e.maxScore() - g.maxScore) < 1e-4)
                }

                // Multi-clause relevance check too
                val lBool = LuceneBoolean.Builder()
                    .add(LuceneTermQuery(Term("title", "shoes")), LuceneClause.Occur.MUST)
                    .build()
                val kBool = BooleanQuery(listOf(BooleanClause(TermQuery("title", "shoes"), Occur.Must)))
                val lRelCollector = BlockGroupingCollector(LuceneSort.RELEVANCE, 10, true, lParents)
                ls.search(lBool, lRelCollector)
                val expectedRel = lRelCollector.getTopGroups(LuceneSort.RELEVANCE, 0, 0, 5)!!
                val gotRel = BlockGroupingSearch(TermQuery("role", "parent")).search(ks, kBool, 0, 10, 5)
                assertEquals(expectedRel.totalHitCount, gotRel.totalHitCount)
                assertEquals(expectedRel.groups.size, gotRel.groups.size)
            }
        }
    }
}
