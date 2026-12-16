package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FacetsGapClosureTest {

    private fun buildSampleFacetIndex(): Pair<InMemoryIndex, FacetsConfig> {
        val cfg = FacetsConfig().apply {
            setMultiValued("tag", true)
            setRequireDimCount("tag", true)
            setHierarchical("date", true)
        }
        val idx = InMemoryIndex().apply {
            addDocument(
                cfg.build(
                    Document(
                        listOf(
                            TextField("body", "kotlin search guide"),
                            NumericDocValuesField("price", 10L),
                            DoubleDocValuesField("rating", 1.5),
                            SortedSetDocValuesField(
                                FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                                FacetsConfig.pathToString(listOf("author", "alice")),
                            ),
                            SortedSetDocValuesField(
                                FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                                FacetsConfig.pathToString(listOf("tag", "kmp")),
                            ),
                            SortedSetDocValuesField(
                                FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                                FacetsConfig.pathToString(listOf("tag", "search")),
                            ),
                            SortedSetDocValuesField(
                                FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                                FacetsConfig.pathToString(listOf("date", "2026", "05")),
                            ),
                        ),
                    ),
                ),
            )
            addDocument(
                cfg.build(
                    Document(
                        listOf(
                            TextField("body", "kotlin library notes"),
                            NumericDocValuesField("price", 25L),
                            DoubleDocValuesField("rating", 3.5),
                            SortedSetDocValuesField(
                                FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                                FacetsConfig.pathToString(listOf("author", "bob")),
                            ),
                            SortedSetDocValuesField(
                                FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                                FacetsConfig.pathToString(listOf("tag", "kmp")),
                            ),
                        ),
                    ),
                ),
            )
            addDocument(
                cfg.build(
                    Document(
                        listOf(
                            TextField("body", "facet ranking"),
                            NumericDocValuesField("price", 40L),
                            DoubleDocValuesField("rating", 4.8),
                            SortedSetDocValuesField(
                                FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                                FacetsConfig.pathToString(listOf("author", "alice")),
                            ),
                            SortedSetDocValuesField(
                                FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                                FacetsConfig.pathToString(listOf("tag", "facets")),
                            ),
                        ),
                    ),
                ),
            )
        }
        return idx to cfg
    }

    @Test
    fun facetsConfigDrillDownTermsIndexingModesAndBuildValidation() {
        val pathField = SortedSetDocValuesField(
            FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
            FacetsConfig.pathToString(listOf("loc", "us", "ca")),
        )
        val raw = Document(listOf(TextField("title", "item"), pathField))

        fun indexedTerms(mode: FacetsConfig.DrillDownTermsIndexing): List<String> {
            val cfg = FacetsConfig().apply {
                setHierarchical("loc", true)
                setDrillDownTermsIndexing("loc", mode)
            }
            assertEquals(mode, cfg.getDrillDownTermsIndexing("loc"))
            return cfg.build(raw).fields
                .filterIsInstance<StringField>()
                .filter { it.name == FacetsConfig.DEFAULT_INDEX_FIELD_NAME }
                .map { it.value }
        }

        assertEquals(emptyList(), indexedTerms(FacetsConfig.DrillDownTermsIndexing.NONE))
        assertEquals(
            listOf(FacetsConfig.pathToString(listOf("loc", "us", "ca"))),
            indexedTerms(FacetsConfig.DrillDownTermsIndexing.FULL_PATH_ONLY),
        )
        assertEquals(
            listOf(
                FacetsConfig.pathToString(listOf("loc", "us")),
                FacetsConfig.pathToString(listOf("loc", "us", "ca")),
            ),
            indexedTerms(FacetsConfig.DrillDownTermsIndexing.ALL_PATHS_NO_DIM),
        )
        assertEquals(
            listOf(
                FacetsConfig.pathToString(listOf("loc")),
                FacetsConfig.pathToString(listOf("loc", "us", "ca")),
            ),
            indexedTerms(FacetsConfig.DrillDownTermsIndexing.DIMENSION_AND_FULL_PATH),
        )
        assertEquals(
            listOf(
                FacetsConfig.pathToString(listOf("loc")),
                FacetsConfig.pathToString(listOf("loc", "us")),
                FacetsConfig.pathToString(listOf("loc", "us", "ca")),
            ),
            indexedTerms(FacetsConfig.DrillDownTermsIndexing.ALL),
        )

        // Single-valued dimension rejects multiple values per doc; non-hierarchical rejects multi-segment paths.
        val flatCfg = FacetsConfig()
        assertFailsWith<IllegalArgumentException> {
            flatCfg.build(
                Document(
                    listOf(
                        SortedSetDocValuesField(
                            FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                            FacetsConfig.pathToString(listOf("cat", "a")),
                        ),
                        SortedSetDocValuesField(
                            FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                            FacetsConfig.pathToString(listOf("cat", "b")),
                        ),
                    ),
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            flatCfg.build(Document(listOf(pathField)))
        }
    }

    @Test
    fun getTopDimsReaderStateGetDocValuesMultiFacetQueryAndDrillDownQueryRewriteVisit() {
        val (idx, cfg) = buildSampleFacetIndex()
        val reader = idx.asReader()
        val searcher = IndexSearcher(reader)
        val state = DefaultSortedSetDocValuesReaderState(reader, cfg)

        // SortedSetDocValuesReaderState.getDocValues() opens composite doc values cleanly
        val dv = state.getDocValues()
        assertNotNull(dv)

        val fc = FacetsCollector()
        searcher.search(MatchAllDocsQuery, fc)
        val counts = SortedSetDocValuesFacetCounts(state, fc)

        val topDims = counts.getTopDims(dimsTopN = 2, topNChildren = 2)
        assertEquals(2, topDims.size)
        // Single-valued "author" has value 3; multi-valued "tag" without dim-count DV reports -1.
        assertEquals("author", topDims[0].dim)
        assertEquals(listOf(LabelAndValue("alice", 2), LabelAndValue("bob", 1)), topDims[0].labelValues)
        assertEquals("tag", topDims[1].dim)
        assertEquals(-1, topDims[1].value)
        assertFailsWith<IllegalArgumentException> { counts.getTopDims(0, 1) }
        assertFailsWith<IllegalArgumentException> { counts.getTopDims(1, 0) }

        // MultiFacetQuery array overloads match exact paths
        val multiArr = MultiFacetQuery(cfg, "author", arrayOf("alice"))
        val multiArrDefault = MultiFacetQuery("tag", arrayOf("kmp"), arrayOf("facets"))
        assertEquals(2, searcher.count(multiArr))
        assertEquals(3, searcher.count(multiArrDefault))

        // DrillDownQuery.rewrite & visit
        val ddq = DrillDownQuery(cfg, TermQuery("body", "kotlin")).apply {
            add("author", "alice")
        }
        val rewritten = ddq.rewrite(searcher)
        assertTrue(rewritten !== ddq)
        val visitedTerms = ArrayList<QueryTerm>()
        ddq.visit(object : QueryVisitor() {
            override fun consumeTerms(query: Query, vararg terms: QueryTerm) {
                visitedTerms.addAll(terms)
            }
        })
        assertTrue(visitedTerms.any { it.field == "body" && it.text == "kotlin" })
        assertEquals(1, searcher.count(ddq))

        // DrillSideways.ConcurrentDrillSidewaysResult container preserves fields
        val res = DrillSideways.ConcurrentDrillSidewaysResult(
            facets = counts,
            hits = searcher.search(MatchAllDocsQuery, 10),
            collectorResult = fc,
            drillDownFacetsCollector = fc,
            drillSidewaysFacetsCollector = listOf(fc),
            drillSidewaysDims = listOf("author"),
        )
        assertEquals(3, res.hits.totalHits)
        assertEquals(listOf("author"), res.drillSidewaysDims)
        assertNotNull(res.drillDownFacetsCollector)
    }

    @Test
    fun rangeGetQueryAndMultiValuesSourceConversionsWork() {
        val (idx, _) = buildSampleFacetIndex()
        val reader = idx.asReader()
        val searcher = IndexSearcher(reader)

        val lr = LongRange("low", 10L, true, 30L, false)
        val dr = DoubleRange("mid", 2.0, true, 4.9, true)

        val longFromMulti = MultiLongValuesSource.fromLongField("price")
        val longFromDouble = DoubleValuesSource.fromLongField("price")
        val doubleFromMulti = MultiDoubleValuesSource.fromDoubleField("rating")
        val doubleFromDvs = DoubleValuesSource.fromDoubleField("rating")

        assertEquals(2, searcher.count(lr.getQuery(MatchAllDocsQuery, longFromMulti)))
        assertEquals(2, searcher.count(lr.getQuery(null, longFromDouble)))
        assertEquals(2, searcher.count(dr.getQuery(MatchAllDocsQuery, doubleFromMulti)))
        assertEquals(2, searcher.count(dr.getQuery(null, doubleFromDvs)))

        // MultiLongValuesSource <-> MultiDoubleValuesSource conversions
        val widened = longFromMulti.toMultiDoubleValuesSource()
        val sortable = doubleFromMulti.toSortableMultiLongValuesSource()
        assertEquals(2, searcher.count(DoubleRange("pLow", 10.0, true, 30.0, false).getQuery(null, widened)))
        val leafCtx = reader.leaves().single()
        val sortableVals = sortable.getValues(leafCtx)
        assertTrue(sortableVals.advanceExact(0))
        val v0 = sortableVals.nextValue()
        assertTrue(sortableVals.advanceExact(1))
        val v1 = sortableVals.nextValue()
        assertTrue(v1 > v0)
    }

    @Test
    fun facetsCollectorManagerAndRandomSamplingFacetsCollectorWork() {
        val idx = InMemoryIndex().apply {
            for (i in 0 until 40) {
                addDocument(
                    Document(
                        listOf(
                            TextField("body", "doc"),
                            SortedSetDocValuesField(
                                FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                                FacetsConfig.pathToString(listOf("bucket", if (i % 2 == 0) "even" else "odd")),
                            ),
                        ),
                    ),
                )
            }
        }
        val reader = idx.asReader()
        val searcher = IndexSearcher(reader)

        // FacetsCollector.MatchingDocs.bits + FacetsCollectorManager.search / searchAfter
        val page1 = FacetsCollectorManager.search(searcher, MatchAllDocsQuery, 15, Sort.INDEXORDER)
        assertEquals(15, page1.topDocs.scoreDocs.size)
        assertEquals(40, page1.facetsCollector.totalHits)
        val firstLeafBits = page1.facetsCollector.getMatchingDocs().single().bits
        assertEquals(40, firstLeafBits.cardinality())
        assertTrue(firstLeafBits.get(0))
        assertTrue(firstLeafBits.get(39))

        val page2 = FacetsCollectorManager.searchAfter(
            searcher,
            page1.topDocs.scoreDocs.last(),
            MatchAllDocsQuery,
            10,
            Sort.INDEXORDER,
            doDocScores = false,
        )
        assertEquals(10, page2.topDocs.scoreDocs.size)
        assertEquals(15, page2.topDocs.scoreDocs.first().docId)
        assertEquals(40, page2.facetsCollector.totalHits)

        // RandomSamplingFacetsCollector as SimpleCollector + createManager
        val directSampler = RandomSamplingFacetsCollector(sampleSize = 10, seed = 42L)
        searcher.search(MatchAllDocsQuery, directSampler)
        val directDocs = directSampler.getMatchingDocs()
        assertTrue(directDocs.isNotEmpty())
        assertEquals(40, directSampler.totalHits)
        assertTrue(directSampler.sampledMatchingDocs.size <= 10)
        assertFalse(directSampler.samplingRate > 1.0)

        val managedSampler = searcher.search(MatchAllDocsQuery, RandomSamplingFacetsCollector.createManager(10, 42L))
        assertContentEquals(
            directDocs.flatMap { it.docs.toList() },
            managedSampler.getMatchingDocs().flatMap { it.docs.toList() },
        )
    }
}
