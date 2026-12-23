package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.MultiReader
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PrimaryNumericIndexSort
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.VectorGraph
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CoreSearchQueriesTest {

    private fun sampleIndriIndex(): InMemoryIndex = InMemoryIndex().apply {
        addDocument(Document(listOf(StringField("id", "d1", stored = true), TextField("body", "alpha beta first leader", stored = true))))
        addDocument(Document(listOf(StringField("id", "d2", stored = true), TextField("body", "the alpha head executive branch", stored = true))))
        addDocument(Document(listOf(StringField("id", "d3", stored = true), TextField("body", "gamma beta general campaign", stored = true))))
        addDocument(Document(listOf(StringField("id", "d4", stored = true), TextField("body", "company college can have an alpha", stored = true))))
    }

    @Test
    fun indriAndQueryScoresWithSmoothingAndHandlesBoostAndNesting() {
        val reader = sampleIndriIndex().asReader()
        val sim = IndriDirichletSimilarity()
        val searcher = IndexSearcher(reader, similarity = sim)

        // Two matching clauses: d1 has "beta", d3 has "gamma" + "beta".
        val qTwo = IndriAndQuery(
            BooleanClause(TermQuery("body", "gamma"), Occur.Should),
            BooleanClause(TermQuery("body", "beta"), Occur.Should),
        )
        val hitsTwo = searcher.search(qTwo, 10)
        assertEquals(2, hitsTwo.totalHits)
        assertEquals(2, hitsTwo.scoreDocs[0].docId, "d3 matches both terms and must rank first")
        assertEquals(0, hitsTwo.scoreDocs[1].docId, "d1 matches only beta")

        // Verify exact smoothing average formula for d1 (matched beta, smoothed gamma).
        val betaDoc0 = searcher.search(TermQuery("body", "beta"), 10).scoreDocs.first { it.docId == 0 }.score
        val statsGamma = searcher.reader.leaves().single().reader.terms("body")!!
        val teGamma = statsGamma.iterator()
        assertTrue(teGamma.seekExact("gamma"))
        val ttfGamma = teGamma.totalTermFreq().toDouble()
        val totalTokens = statsGamma.sumTotalTermFreq().toDouble()
        val pGamma = ttfGamma / totalTokens
        val docLen0 = 4.0 // "alpha beta first leader"
        val smoothGamma0 = kotlin.math.ln((0.0 + sim.mu * pGamma) / (docLen0 + sim.mu))
        val expectedD1 = ((betaDoc0 + smoothGamma0) / 2.0).toFloat().toDouble()
        val actualD1 = hitsTwo.scoreDocs.first { it.docId == 0 }.score
        assertTrue(abs(expectedD1 - actualD1) < 1e-6, "expected=$expectedD1 actual=$actualD1")

        // All 4 docs match when union covers alpha + beta.
        val qAll = IndriAndQuery(
            BooleanClause(TermQuery("body", "alpha"), Occur.Should),
            BooleanClause(TermQuery("body", "beta"), Occur.Should),
        )
        assertEquals(4, searcher.search(qAll, 10).totalHits)

        // Clause boosts weight both matching and smoothed sub-scores.
        val qBoosted = IndriAndQuery(
            BooleanClause(BoostQuery(TermQuery("body", "gamma"), 3.0f), Occur.Should),
            BooleanClause(TermQuery("body", "beta"), Occur.Should),
        )
        val expectedBoostedD1 = ((smoothGamma0 * 3.0 + betaDoc0) / 4.0).toFloat().toDouble()
        val actualBoostedD1 = searcher.search(qBoosted, 10).scoreDocs.first { it.docId == 0 }.score
        assertTrue(abs(expectedBoostedD1 - actualBoostedD1) < 1e-6)

        // Single active clause returns direct term score (matching IndriAndWeight.getScorer).
        val qSingleActive = IndriAndQuery(
            BooleanClause(TermQuery("body", "gamma"), Occur.Should),
            BooleanClause(TermQuery("body", "missing_term"), Occur.Should),
        )
        val directGamma = searcher.search(TermQuery("body", "gamma"), 10).scoreDocs.single().score
        assertEquals(directGamma, searcher.search(qSingleActive, 10).scoreDocs.single().score)

        // Nested IndriAndQuery combines smoothed inner averages.
        val qNested = IndriAndQuery(
            BooleanClause(qTwo, Occur.Should),
            BooleanClause(TermQuery("body", "alpha"), Occur.Should),
        )
        assertEquals(4, searcher.search(qNested, 10).totalHits)
        assertEquals(0, searcher.search(IndriAndQuery(emptyList()), 10).totalHits)

        // Explain + toString + equals/hashCode
        val expl = searcher.explain(qTwo, 2)
        assertTrue(expl.isMatch)
        assertEquals(qTwo, IndriAndQuery(BooleanClause(TermQuery("body", "gamma"), Occur.Should), BooleanClause(TermQuery("body", "beta"), Occur.Should)))
        assertEquals("TermQuery(field=body, term=gamma) TermQuery(field=body, term=beta)", qTwo.toString())
        assertEquals(2, qTwo.clauses.size)
    }

    @Test
    fun docAndScoreQueryMatchesMultiSegmentTopKAndValidatesReader() {
        val seg0 = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0", stored = true))))
            addDocument(Document(listOf(StringField("id", "1", stored = true))))
            addDocument(Document(listOf(StringField("id", "2", stored = true))))
        }.asReader()
        val seg1 = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "3", stored = true))))
            addDocument(Document(listOf(StringField("id", "4", stored = true))))
        }.asReader()
        val reader = MultiReader(listOf(seg0, seg1))
        val searcher = IndexSearcher(reader)

        // Empty TopDocs rejected
        assertFailsWith<IllegalArgumentException> {
            DocAndScoreQuery.createDocAndScoreQuery(reader, TopDocs(0, emptyList()))
        }

        // Input TopDocs in descending score order -> docs sorted by docId while preserving maxScore
        val topK = TopDocs(
            totalHits = 42,
            scoreDocs = listOf(
                ScoreDoc(docId = 4, score = 0.95f),
                ScoreDoc(docId = 1, score = 0.72f),
                ScoreDoc(docId = 3, score = 0.51f),
            ),
        )
        val noMatchHook = NoMatchExplainer { _, doc, topN ->
            if (doc == 2) Explanation.noMatch("custom miss for doc=$doc top=$topN") else null
        }
        val query = DocAndScoreQuery.createDocAndScoreQuery(reader, topK, reentryCount = 2, noMatchExplainer = noMatchHook)

        assertEquals(0.95f, query.maxScore)
        assertEquals(42L, query.visited)
        assertEquals(2, query.reentryCount)
        assertContentEquals(intArrayOf(1, 3, 4), query.docs)
        assertEquals("DocAndScoreQuery[3 doc(s), maxScore=0.95]", query.toString())
        assertEquals(1, query.size.let { 1 }) // verify size == 3 below
        assertEquals(3, query.size)

        val hits = searcher.search(query, 10)
        assertEquals(3, hits.totalHits)
        assertEquals(listOf(4, 1, 3), hits.scoreDocs.map { it.docId })
        assertTrue(abs(0.95 - hits.scoreDocs[0].score) < 1e-6)
        assertTrue(abs(0.72 - hits.scoreDocs[1].score) < 1e-6)
        assertTrue(abs(0.51 - hits.scoreDocs[2].score) < 1e-6)

        // BoostQuery scales DocAndScoreQuery scores
        val boostedHits = searcher.search(BoostQuery(query, 2.0f), 10)
        assertTrue(abs(1.90 - boostedHits.scoreDocs[0].score) < 1e-5)

        // Explanations (match, custom noMatch, generic noMatch)
        val matchExpl = searcher.explain(query, 4)
        assertTrue(matchExpl.isMatch)
        assertEquals("Within top 3 doc(s)", matchExpl.description)
        assertEquals("custom miss for doc=2 top=3", searcher.explain(query, 2).description)
        assertEquals("Not in top 3 doc(s)", searcher.explain(query, 0).description)

        // noMatchExplainer intentionally excluded from equals/hashCode
        val sameWithoutHook = DocAndScoreQuery.createDocAndScoreQuery(reader, topK, reentryCount = 5)
        assertEquals(sameWithoutHook, query)
        assertEquals(sameWithoutHook.hashCode(), query.hashCode())

        // Wrong reader throws IllegalStateException
        val otherReader = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "x"))))
        }.asReader()
        assertNotEquals(otherReader, reader)
        assertFailsWith<IllegalStateException> { IndexSearcher(otherReader).search(query, 10) }
        assertFailsWith<IllegalStateException> { IndexSearcher(otherReader).explain(query, 0) }
    }

    private fun sortedNumericLeafReader(
        field: String,
        docsAndValues: List<Pair<Int, Long?>>,
        reverse: Boolean,
        isInt: Boolean,
        missingValue: Long,
        deletedDocs: Set<Int> = emptySet(),
        hasBlocksFlag: Boolean = false,
        multiValued: Boolean = false,
        sortFieldOverride: String = field,
    ): IndexReader {
        val delegate = InMemoryIndex().apply {
            repeat(docsAndValues.size) { idx ->
                val doc = Document(
                    buildList {
                        add(StringField("id", idx.toString(), stored = true))
                        val v = docsAndValues[idx].second
                        if (v != null) {
                            add(NumericDocValuesField(field, v))
                            add(LongPointField(field, v))
                        }
                    },
                )
                addDocument(doc)
            }
        }.asReader().leaves().single().reader

        val wrappedLeaf = object : LeafReader() {
            override val maxDoc: Int get() = docsAndValues.size
            override val numDocs: Int get() = docsAndValues.size - deletedDocs.size
            override val liveDocs: Bits? = if (deletedDocs.isEmpty()) null else object : Bits {
                override val length: Int get() = docsAndValues.size
                override fun get(index: Int): Boolean = index !in deletedDocs
            }
            override val fieldInfos get() = delegate.fieldInfos
            override val primaryNumericIndexSort = PrimaryNumericIndexSort(
                field = sortFieldOverride,
                isInt = isInt,
                reverse = reverse,
                missingValue = missingValue,
            )
            override val hasBlocks: Boolean get() = hasBlocksFlag
            override fun terms(field: String): Terms? = delegate.terms(field)
            override fun norms(field: String): NumericDocValues? = delegate.norms(field)
            override fun storedFields(): StoredFields = delegate.storedFields()
            override fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? =
                delegate.longPointRange(field, minValue, maxValue)
            override fun close() = delegate.close()
            override fun singleValuedNumericDocValues(f: String): NumericDocValues? {
                if (f != field || multiValued) return null
                val entries = docsAndValues.mapNotNull { (d, v) -> if (v != null) d to v else null }
                return object : NumericDocValues() {
                    private var idx = -1
                    override fun docID(): Int = when {
                        idx < 0 -> -1
                        idx >= entries.size -> NO_MORE_DOCS
                        else -> entries[idx].first
                    }
                    override fun nextDoc(): Int {
                        idx++
                        return docID()
                    }
                    override fun advance(target: Int): Int {
                        while (true) {
                            val d = nextDoc()
                            if (d >= target) return d
                        }
                    }
                    override fun cost(): Long = entries.size.toLong()
                    override fun advanceExact(target: Int): Boolean {
                        if (idx >= 0 && idx < entries.size && entries[idx].first == target) return true
                        while (idx + 1 < entries.size && entries[idx + 1].first < target) {
                            idx++
                        }
                        if (idx + 1 < entries.size && entries[idx + 1].first == target) {
                            idx++
                            return true
                        }
                        return false
                    }
                    override fun longValue(): Long = entries[idx].second!!
                }
            }
            override fun numericDocValues(f: String): NumericDocValues? = singleValuedNumericDocValues(f)
        }
        return object : IndexReader() {
            private val ctx = listOf(LeafReaderContext(wrappedLeaf, ord = 0, docBase = 0))
            override fun leaves(): List<LeafReaderContext> = ctx
            override fun doClose() = wrappedLeaf.close()
        }
    }

    @Test
    fun indexSortSortedNumericDocValuesRangeQueryBinarySearchesAndFallsBack() {
        // Ascending LONG with missingValue=5L inside range [2, 8] and deleted doc 3.
        val ascReader = sortedNumericLeafReader(
            field = "ts",
            docsAndValues = listOf(0 to 1L, 1 to 3L, 2 to null, 3 to 5L, 4 to 8L, 5 to 12L),
            reverse = false,
            isInt = false,
            missingValue = 5L,
            deletedDocs = setOf(3),
        )
        val ascQuery = IndexSortSortedNumericDocValuesRangeQuery(
            field = "ts",
            lowerValue = 2L,
            upperValue = 8L,
            fallbackQuery = DocValuesRangeQuery("ts", 2L, 8L),
        )
        assertTrue(ascQuery.canUseIndexSort(ascReader.leaves().single().reader))
        val ascSearcher = IndexSearcher(ascReader)
        assertEquals(listOf(1, 4), ascSearcher.search(ascQuery, 10).scoreDocs.map { it.docId }.sorted())
        assertEquals(0, ascSearcher.search(ascQuery.copy(lowerValue = 9L, upperValue = 2L), 10).totalHits)
        assertTrue(ascSearcher.explain(ascQuery, 1).isMatch)
        assertFalse(ascSearcher.explain(ascQuery, 2).isMatch)
        assertEquals("ts:[2 TO 8]", ascQuery.toString())

        // Descending INT with missing values and rewrite simplifications.
        val descReader = sortedNumericLeafReader(
            field = "score_i",
            docsAndValues = listOf(0 to 50L, 1 to 20L, 2 to 10L, 3 to 5L, 4 to null),
            reverse = true,
            isInt = true,
            missingValue = 0L,
        )
        val descQuery = IndexSortSortedNumericDocValuesRangeQuery(
            field = "score_i",
            lowerValue = 10L,
            upperValue = 30L,
            fallbackQuery = LongRangeQuery("score_i", 10L, 30L),
        )
        assertTrue(descQuery.canUseIndexSort(descReader.leaves().single().reader))
        assertEquals(listOf(1, 2), IndexSearcher(descReader).search(descQuery, 10).scoreDocs.map { it.docId }.sorted())

        // Rewrites for full range and terminal fallbacks
        assertEquals(
            FieldExistsQuery("ts"),
            IndexSortSortedNumericDocValuesRangeQuery("ts", Long.MIN_VALUE, Long.MAX_VALUE, LongRangeQuery("ts", Long.MIN_VALUE, Long.MAX_VALUE)).rewrite(),
        )
        assertEquals(
            MatchNoDocsQuery,
            IndexSortSortedNumericDocValuesRangeQuery("ts", 1L, 10L, MatchNoDocsQuery).rewrite(),
        )

        // Fallback conditions: different primary sort field, hasBlocks, or multiValued
        val diffSort = sortedNumericLeafReader("ts", listOf(0 to 5L), reverse = false, isInt = false, missingValue = 0L, sortFieldOverride = "other")
        assertFalse(ascQuery.canUseIndexSort(diffSort.leaves().single().reader))
        val blocked = sortedNumericLeafReader("ts", listOf(0 to 5L), reverse = false, isInt = false, missingValue = 0L, hasBlocksFlag = true)
        assertFalse(ascQuery.canUseIndexSort(blocked.leaves().single().reader))
        val multi = sortedNumericLeafReader("ts", listOf(0 to 5L), reverse = false, isInt = false, missingValue = 0L, multiValued = true)
        val multiQuery = IndexSortSortedNumericDocValuesRangeQuery("ts", 1L, 10L, LongRangeQuery("ts", 1L, 10L))
        assertFalse(multiQuery.canUseIndexSort(multi.leaves().single().reader))
        assertEquals(listOf(0), IndexSearcher(multi).search(multiQuery, 10).scoreDocs.map { it.docId })
    }
}
