package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.automaton.ByteRunAutomaton
import com.oddlyclever.kucene.store.automaton.CharacterRunAutomaton
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SearchAndSandboxGapClosureTest {
    @Test
    fun iteratorsAndBuildersWork() {
        val t1 = TermQuery("body", "alpha")
        val t2 = TermQuery("body", "beta")
        val bq = BooleanQuery(listOf(BooleanClause(t1, Occur.Must), BooleanClause(t2, Occur.Should)))
        assertEquals(2, bq.toList().size)

        val dmq = DisjunctionMaxQuery(listOf(t1, t2), 0.1f)
        assertEquals(listOf<Query>(t1, t2), dmq.toList())

        val logOdds = LogOddsFusionQuery(listOf(t1, t2))
        assertEquals(listOf<Query>(t1, t2), logOdds.toList())

        val builtPhrase = PhraseQuery.Builder()
            .setMaxTerms(3)
            .setSlop(1)
            .add("body", "alpha")
            .add(QueryTerm("body", "beta"), 2)
            .build()
        assertEquals(PhraseQuery("body", listOf("alpha", "beta"), slop = 1, positions = listOf(0, 2)), builtPhrase)

        assertFailsWith<IllegalArgumentException> {
            PhraseQuery.Builder().setMaxTerms(0)
        }
        assertFailsWith<IllegalArgumentException> {
            PhraseQuery.Builder().setMaxTerms(1).add("body", "a").add("body", "b")
        }
        assertFailsWith<IllegalArgumentException> {
            PhraseQuery.Builder().add("body", "a").add("title", "b")
        }
    }

    @Test
    fun automataHelpersAndMultiTermFactoriesWork() {
        val prefixAuto = PrefixQuery.toAutomaton("pre".encodeToByteArray())
        val prefixRun = ByteRunAutomaton(prefixAuto)
        assertTrue(prefixRun.run("prefix".encodeToByteArray()))
        assertFalse(prefixRun.run("pr".encodeToByteArray()))

        val wildcardAuto = WildcardQuery.toAutomaton(QueryTerm("body", "f**?x\\*"))
        val wildcardRun = CharacterRunAutomaton(wildcardAuto)
        assertTrue(wildcardRun.run("fabcx*"))
        assertFalse(wildcardRun.run("fx*"))

        val rangeQuery = TermRangeQuery.newStringRange("body", "alpha", "gamma", includeLower = true, includeUpper = false)
        assertEquals(TermRangeQuery("body", "alpha", "gamma", includeLower = true, includeUpper = false), rangeQuery)
        val scoredRange = TermRangeQuery.newStringRange(
            "body", "alpha", "gamma", includeLower = true, includeUpper = false,
            rewriteMethod = MultiTermRewrite.ScoringBoolean,
        )
        assertTrue(scoredRange.rewrite == MultiTermRewrite.ScoringBoolean)
        val rangeRun = ByteRunAutomaton(TermRangeQuery.toAutomaton("b", "d", includeLower = true, includeUpper = false))
        assertTrue(rangeRun.run("b".encodeToByteArray()))
        assertTrue(rangeRun.run("cat".encodeToByteArray()))
        assertFalse(rangeRun.run("d".encodeToByteArray()))

        assertEquals(MultiTermRewrite.TopTermsBlendedFreqScoring(15), FuzzyQuery.defaultRewriteMethod(15))
        val fuzzyCompiled = FuzzyQuery("body", "lucene", maxEdits = 1, prefixLength = 1, transpositions = true).getAutomata()
        assertEquals(CompiledAutomaton.AUTOMATON_TYPE.NORMAL, fuzzyCompiled.type)
        val fuzzyRun = assertNotNull(fuzzyCompiled.runAutomaton)
        assertTrue(fuzzyRun.run("lucne".encodeToByteArray()))
        assertFalse(fuzzyRun.run("xucene".encodeToByteArray()))
    }

    @Test
    fun termInSetFieldExistsKnnAndRescorerHelpersWork() {
        val tset = TermInSetQuery("tag", linkedSetOf("zeta", "alpha", "beta"))
        val sortedBytes = tset.getBytesRefIterator().asSequence().map { it.decodeToString() }.toList()
        assertEquals(listOf("alpha", "beta", "zeta"), sortedBytes)

        val iodv = TermInSetQuery.newIndexOrDocValuesQuery("tag", listOf("alpha", "beta"))
        assertEquals(tset.field, (iodv.indexQuery as TermInSetQuery).field)
        assertTrue(iodv.getRandomAccessQuery() is SortedDocValuesSetQuery)

        val floatKnn = KnnFloatVectorQuery("vec", floatArrayOf(1f, 2f), 2)
        val copyF = floatKnn.getTargetCopy()
        copyF[0] = 99f
        assertEquals(1f, floatKnn.getTargetCopy()[0])

        val byteKnn = KnnByteVectorQuery("bvec", byteArrayOf(3, 4), 2)
        val copyB = byteKnn.getTargetCopy()
        copyB[0] = 99
        assertEquals(3.toByte(), byteKnn.getTargetCopy()[0])

        val rFloat = RescoreTopNQuery.createFullPrecisionRescorerQuery(MatchAllDocsQuery, floatArrayOf(1f, 0f), "vec", 5)
        assertTrue(rFloat.valuesSource is FullPrecisionFloatVectorSimilarityValuesSource)
        val rHalf = RescoreTopNQuery.createFullPrecisionRescorerQuery(MatchAllDocsQuery, shortArrayOf(1, 2), "hvec", 5)
        assertTrue(rHalf.valuesSource is FullPrecisionFloat16VectorSimilarityValuesSource)
    }

    @Test
    fun fieldExistsIteratorCacheSortPopulateScoresAndValuesSourcesWork() {
        val idx = InMemoryIndex()
        idx.addDocument(
            Document.of(
                StringField("id", "0"),
                TextField("body", "alpha beta"),
                NumericDocValuesField("num", 10L),
                DoubleDocValuesField("score_d", 2.5),
                SortedDocValuesField("tag", "t0"),
            ),
        )
        idx.addDocument(
            Document.of(
                StringField("id", "1"),
                TextField("body", "alpha"),
                DoubleDocValuesField("score_d", 5.5),
            ),
        )
        val reader = idx.asReader()
        val leaf = reader.leaves().single().reader
        val numIt = assertNotNull(FieldExistsQuery.getDocValuesDocIdSetIterator("num", leaf))
        assertEquals(0, numIt.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, numIt.nextDoc())
        assertNotNull(FieldExistsQuery.getDocValuesDocIdSetIterator("tag", leaf))
        assertNull(FieldExistsQuery.getDocValuesDocIdSetIterator("missing", leaf))

        val searcher = IndexSearcher(reader)
        assertNotNull(searcher.getTopReaderContext())
        assertNotNull(IndexSearcher.getDefaultSimilarity())
        assertNotNull(IndexSearcher.getDefaultQueryCachingPolicy())
        val cache = LRUQueryCache(8, 1024L * 1024L)
        assertEquals(10f, cache.getSkipCacheFactor())
        cache.setSkipCacheFactor(25f)
        assertEquals(25f, cache.getSkipCacheFactor())
        IndexSearcher.setDefaultQueryCache(cache)
        try {
            assertSame(cache, IndexSearcher.getDefaultQueryCache())
        } finally {
            IndexSearcher.setDefaultQueryCache(null)
        }

        val sort = Sort.of(SortField.DoubleField("score_d", reverse = true), SortField.Doc())
        assertSame(sort, sort.rewrite(searcher))
        val meta = LeafMetaData(10, com.oddlyclever.kucene.store.Version.LATEST, sort, hasBlocks = false)
        assertEquals(SortField.DoubleField("score_d", reverse = true), Sort.getPrimarySortField(meta))
        assertNull(Sort.getPrimarySortField(leaf))

        val col = TopFieldCollector(sort, numHits = 10)
        val q = TermQuery("body", "alpha")
        searcher.search(q, col)
        assertFalse(col.isEarlyTerminated())
        val rawHits = Array(col.topDocs().fieldDocs.size) { i ->
            ScoreDoc(col.topDocs().fieldDocs[i].docId, Float.NaN)
        }
        TopFieldCollector.populateScores(rawHits, searcher, q)
        val directScores = searcher.search(q, 10).scoreDocs.associate { it.docId to it.score }
        for (hit in rawHits) {
            assertTrue(abs(directScores.getValue(hit.docId) - hit.score) < 1e-5f)
        }

        val customSrc = DoubleValuesSource.fromField("num") { v -> v * 2.5 }
        val longSrc = customSrc.toLongValuesSource()
        val sortableLongSrc = DoubleValuesSource.fromDoubleField("score_d").toSortableLongDoubleValuesSource()
        assertFalse(longSrc.needsScores())
        assertEquals(longSrc, customSrc.toLongValuesSource())
        assertTrue(sortableLongSrc.toDoubleValuesSource().getSortField(false) is SortField.Values)
        val expl = customSrc.explain(reader.leaves().single(), 0, Explanation.match(1.0, "base"))
        assertTrue(expl.isMatch)
        assertEquals(25.0, expl.value)

        val scorable = object : Scorable() {
            override fun score(): Float = 3.25f
        }
        val dvFromScorer = DoubleValuesSource.fromScorer(scorable)
        assertTrue(dvFromScorer.advanceExact(0))
        assertEquals(3.25f.toDouble(), dvFromScorer.doubleValue())

        val pis = PointInSetQuery.longs("p", 1L, 2L)
        assertEquals(1, pis.getNumDims())

        val emptyMulti = IntPointMultiRangeBuilder("ir", 1).build()
        assertEquals(MatchNoDocsQuery, emptyMulti)
        val directEmptyMulti = object : MultiRangeQuery("ir", 1, Int.SIZE_BYTES, emptyList()) {}
        assertEquals(MatchNoDocsQuery, directEmptyMulti.rewrite(searcher))

        val prq = PointRangeQuery("pr", ByteArray(4), ByteArray(4) { -1 }, 1)
        val visited = HashSet<String>()
        val fv = object : QueryVisitor() {
            override fun acceptField(field: String): Boolean {
                visited += field
                return field != "skip"
            }
        }
        prq.visit(fv)
        assertEquals(setOf("pr"), visited)
    }
}
