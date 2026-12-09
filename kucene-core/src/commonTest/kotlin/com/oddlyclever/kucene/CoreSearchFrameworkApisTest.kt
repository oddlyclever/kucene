package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.IOBooleanSupplier
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipper
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.Terms
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CoreSearchFrameworkApisTest {
    @Test
    fun attributeFactorySupportsBoostAttributes() {
        val boost = AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY.createAttributeInstance(BoostAttribute::class)
        assertTrue(boost is BoostAttributeImpl)
        (boost as BoostAttribute).setBoost(2.5f)
        assertEquals(2.5f, boost.getBoost())

        val maxNonComp = AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY
            .createAttributeInstance(MaxNonCompetitiveBoostAttribute::class)
        assertTrue(maxNonComp is MaxNonCompetitiveBoostAttributeImpl)
        val mc = maxNonComp as MaxNonCompetitiveBoostAttribute
        mc.setMaxNonCompetitiveBoost(1.25f)
        mc.setCompetitiveTerm("alpha".encodeToByteArray())
        assertEquals(1.25f, mc.getMaxNonCompetitiveBoost())
        assertEquals("alpha", mc.getCompetitiveTerm()?.decodeToString())
    }

    @Test
    fun totalHitsDocIdStreamsAndFeatureBuffersWork() {
        val totalHits = TotalHits(12L, TotalHits.Relation.GreaterThanOrEqualTo)
        assertEquals("12+ hits", totalHits.toString())

        val stream = object : DocIdStream() {
            private val docs = intArrayOf(1, 3, 7, 10)
            private var pos = 0

            override fun forEach(upTo: Int, consumer: CheckedIntConsumer<Throwable>) {
                while (pos < docs.size && docs[pos] < upTo) {
                    consumer.accept(docs[pos++])
                }
            }

            override fun count(upTo: Int): Int {
                var c = 0
                while (pos < docs.size && docs[pos] < upTo) {
                    pos++
                    c++
                }
                return c
            }

            override fun intoArray(upTo: Int, array: IntArray): Int {
                var written = 0
                while (pos < docs.size && docs[pos] < upTo && written < array.size) {
                    array[written++] = docs[pos++]
                }
                return written
            }

            override fun mayHaveRemaining(): Boolean = pos < docs.size
        }

        val collected = ArrayList<Int>()
        stream.forEach(8) { collected.add(it) }
        assertEquals(listOf(1, 3, 7), collected)
        assertTrue(stream.mayHaveRemaining())
        assertEquals(1, stream.count())
        assertFalse(stream.mayHaveRemaining())

        val featBuf = DocAndFloatFeatureBuffer().apply {
            growNoCopy(4)
            docs[0] = 0; features[0] = 1.0f
            docs[1] = 1; features[1] = 2.0f
            docs[2] = 2; features[2] = 3.0f
            size = 3
        }
        val live = object : Bits {
            override fun get(index: Int): Boolean = index != 1
            override val length: Int = 3
        }
        featBuf.apply(live)
        assertEquals(2, featBuf.size)
        assertEquals(listOf(0, 2), featBuf.docs.take(2))
        assertEquals(listOf(1.0f, 3.0f), featBuf.features.take(2))

        val accBuf = DocAndScoreAccBuffer()
        accBuf.copyFrom(featBuf)
        assertEquals(2, accBuf.size)
        assertEquals(3.0, accBuf.scores[1])

        val acceptDocs = AcceptDocs.fromLiveDocs(live, maxDoc = 3)
        assertEquals(3, acceptDocs.cost())
        val acceptList = ArrayList<Int>()
        val ait = acceptDocs.iterator()
        while (true) {
            val d = ait.nextDoc()
            if (d == DocIdSetIterator.NO_MORE_DOCS) break
            acceptList.add(d)
        }
        assertEquals(listOf(0, 2), acceptList)
    }

    @Test
    fun weightsScorersImpactsDisiAndTermScorer() {
        val impactsEnum = object : ImpactsEnum() {
            private val docs = intArrayOf(0, 1, 4, 5)
            private val freqs = intArrayOf(1, 1, 5, 6)
            private var idx = -1

            override fun docID(): Int = when {
                idx < 0 -> -1
                idx >= docs.size -> DocIdSetIterator.NO_MORE_DOCS
                else -> docs[idx]
            }

            override fun nextDoc(): Int {
                idx++
                return docID()
            }

            override fun advance(target: Int): Int {
                if (idx < 0) idx = 0
                while (idx < docs.size && docs[idx] < target) idx++
                return docID()
            }

            override fun cost(): Long = docs.size.toLong()
            override fun freq(): Int = freqs[idx]
            override fun nextPosition(): Int = -1
            override fun startOffset(): Int = -1
            override fun endOffset(): Int = -1
            override fun payload(): ByteArray? = null

            override fun advanceShallow(target: Int): Int = if (target <= 3) 3 else 7
            override fun blockImpacts(): List<Impact> =
                if ((docID() >= 0 && docID() <= 3) || idx < 0) {
                    listOf(Impact(1, 1L))
                } else {
                    listOf(Impact(6, 1L))
                }
        }

        val simScorer = object : SimScorer {
            override fun score(freq: Float, norm: Long): Float = freq
        }
        val ts = TermScorer(impactsEnum, simScorer, norms = null, topScores = true)
        assertEquals(3, ts.advanceShallow(0))
        assertEquals(1.0f, ts.getMaxScore(3))
        ts.setMinCompetitiveScoreValue(2.0f)
        val hits = ArrayList<Int>()
        val it = ts.iterator()
        while (true) {
            val d = it.nextDoc()
            if (d == DocIdSetIterator.NO_MORE_DOCS) break
            hits.add(d)
        }
        // Block [0..3] had max score 1.0 < minCompetitiveScore 2.0, so it skipped straight to 4, 5!
        assertEquals(listOf(4, 5), hits)

        val csSupplier = ConstantScoreScorerSupplier.matchAll(2.5f, ScoreMode.TOP_SCORES, maxDoc = 3)
        val csScorer = csSupplier.get(3L)
        val wrappedScorer = object : FilterScorer(csScorer) {}
        assertSame(csScorer, wrappedScorer.unwrap())
        assertEquals(2.5f, wrappedScorer.score())
        csScorer.setMinCompetitiveScoreValue(3.0f)
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, csScorer.iterator().nextDoc())

        val vecScorer = object : VectorScorer {
            private var d = -1
            private val inner = IntArrayDocIdSetIterator(intArrayOf(0, 2, 3))
            override fun score(): Float = (d + 1) * 0.5f
            override fun iterator(): DocIdSetIterator = object : DocIdSetIterator() {
                override fun docID() = inner.docID().also { d = it }
                override fun nextDoc() = inner.nextDoc().also { d = it }
                override fun advance(target: Int) = inner.advance(target).also { d = it }
                override fun cost() = inner.cost()
            }
        }
        val vecBuf = DocAndFloatFeatureBuffer()
        vecScorer.bulk(IntArrayDocIdSetIterator(intArrayOf(0, 1, 2, 3)))
            .nextDocsAndScores(4, acceptDocs = null, vecBuf)
        assertEquals(3, vecBuf.size)
        assertEquals(listOf(0, 2, 3), vecBuf.docs.take(3))
        assertEquals(listOf(0.5f, 1.5f, 2.0f), vecBuf.features.take(3))
    }

    @Test
    fun indriAndWeightScorerPointRangeAndCache() {
        val index = InMemoryIndex()
        index.addDocument(
            Document(
                listOf(
                    TextField("body", "quick brown fox"),
                    IntPoint.field("price", 15),
                ),
            ),
        )
        index.addDocument(
            Document(
                listOf(
                    TextField("body", "lazy brown dog"),
                    IntPoint.field("price", 40),
                ),
            ),
        )
        val searcher = IndexSearcher(index.asReader())

        val indriQuery = IndriAndQuery(
            listOf(
                BooleanClause(BoostQuery(TermQuery("body", "quick"), 2.0f), Occur.Should),
                BooleanClause(TermQuery("body", "brown"), Occur.Should),
            ),
        )
        val indriWeight = IndriAndWeight(indriQuery, searcher, ScoreMode.COMPLETE)
        val leaf = searcher.leaves.first()
        val scorer = indriWeight.scorer(leaf)
        assertNotNull(scorer)
        assertEquals(0, scorer.iterator().nextDoc())
        assertTrue(scorer.score() > 1.0f)
        assertTrue(indriWeight.explain(leaf, 0).isMatch)

        val lruCache = LRUQueryCache(16, 1024L * 1024L)
        val cachedWeight = lruCache.doCache(indriWeight, UsageTrackingQueryCachingPolicy())
        val filterWeight = object : FilterWeight(cachedWeight) {}
        assertEquals(indriQuery, filterWeight.getQuery())
        assertNotNull(filterWeight.bulkScorer(leaf))

        val rangeQuery = PointRangeQuery(
            fieldName = "price",
            lowerPoint = IntPoint.pack(10),
            upperPoint = IntPoint.pack(25),
            numDims = 1,
        )
        val hits = searcher.search(rangeQuery, 10)
        assertEquals(1, hits.totalHits)
        assertEquals(0, hits.scoreDocs[0].docId)

        val ndvRange = NumericDocValuesRangeQuery("price", 10L, 25L)
        assertEquals("price", ndvRange.getField())
        assertEquals(10L, ndvRange.lowerValue())
        assertEquals(25L, ndvRange.upperValue())
        assertEquals(DocValuesRangeQuery("price", 10L, 25L), ndvRange.toQuery())
    }

    @Test
    fun matchesPhraseFuzzyAndMultiTermRewrites() {
        val index = InMemoryIndex()
        index.addDocument(
            Document(
                listOf(
                    TextField("title", "apache lucene search engine"),
                    SortedDocValuesField("tag", "alpha"),
                ),
            ),
        )
        index.addDocument(
            Document(
                listOf(
                    TextField("title", "apache kucene core engine"),
                    SortedDocValuesField("tag", "beta"),
                ),
            ),
        )
        val searcher = IndexSearcher(index.asReader())
        val leaf = searcher.leaves.first()

        val disMatches = MatchesUtils.disjunction(
            leaf,
            doc = 0,
            query = TermQuery("title", "lucene"),
            field = "title",
            terms = listOf("engine", "apache").iterator(),
        )
        assertNotNull(disMatches)
        val positions = ArrayList<Int>()
        while (disMatches.next()) {
            positions.add(disMatches.startPosition())
        }
        assertEquals(listOf(0, 3), positions)

        val namedQuery = NamedMatches.wrapQuery("q1", TermQuery("title", "lucene"))
        val topMatches = searcher.matches(namedQuery, docId = 0)
        assertNotNull(topMatches)
        val namedList = NamedMatches.findNamedMatches(topMatches)
        assertEquals(listOf("q1"), namedList.map { it.getName() })

        // Exact & sloppy phrase matchers over postings
        val pe0 = leaf.reader.terms("title")!!.iterator().let { te ->
            assertTrue(te.seekExact("apache"))
            te.postings(PostingsEnum.POSITIONS)
        }
        val pe1 = leaf.reader.terms("title")!!.iterator().let { te ->
            assertTrue(te.seekExact("lucene"))
            te.postings(PostingsEnum.POSITIONS)
        }
        assertEquals(0, pe0.advance(0))
        assertEquals(0, pe1.advance(0))
        val exact = ExactPhraseMatcher(listOf(pe0, pe1), intArrayOf(0, 1))
        exact.resetPositions()
        assertTrue(exact.nextMatch())
        assertFalse(exact.nextMatch())

        val peA = leaf.reader.terms("title")!!.iterator().let { te ->
            assertTrue(te.seekExact("apache"))
            te.postings(PostingsEnum.POSITIONS)
        }
        val peB = leaf.reader.terms("title")!!.iterator().let { te ->
            assertTrue(te.seekExact("engine"))
            te.postings(PostingsEnum.POSITIONS)
        }
        assertEquals(0, peA.advance(0))
        assertEquals(0, peB.advance(0))
        val sloppy = SloppyPhraseMatcher(listOf(peA, peB), intArrayOf(0, 1), slop = 2)
        sloppy.resetPositions()
        assertTrue(sloppy.nextMatch())
        assertEquals(0, sloppy.startPosition())
        assertEquals(3, sloppy.endPosition())

        // FuzzyTermsEnum + MultiTermQuery + TopTermsRewrite
        val terms = leaf.reader.terms("title")!!
        val fte = FuzzyTermsEnum(terms, "lucne", maxEdits = 2, prefixLength = 0, transpositions = true)
        val matched = ArrayList<Pair<String, Float>>()
        while (true) {
            val t = fte.next() ?: break
            matched.add(t to fte.getBoost())
        }
        assertTrue(matched.any { it.first == "lucene" && abs(it.second - 0.8f) < 1e-4f })

        val topRewrite = object : TopTermsRewrite<MutableList<String>>(size = 1) {
            override fun getTopLevelBuilder(): MutableList<String> = ArrayList()
            override fun build(builder: MutableList<String>): Query =
                if (builder.isEmpty()) MatchNoDocsQuery else TermInSetQuery("title", builder.toSet())
            override fun addClause(
                topLevel: MutableList<String>,
                field: String,
                term: String,
                docCount: Int,
                boost: Float,
            ) {
                topLevel.add(term)
            }
        }
        val mtq = object : MultiTermQuery("title", topRewrite) {
            override fun getTermsEnum(terms: Terms) =
                FuzzyTermsEnum(terms, "lucne", maxEdits = 2, prefixLength = 0, transpositions = true)
        }
        val rewritten = mtq.rewrite(searcher)
        assertEquals(1, searcher.count(rewritten))
    }

    @Test
    fun skipBlockDocValuesIteratorsExecutorsAndMultiset() {
        val rawVals = longArrayOf(10L, 12L, 50L, 60L)
        val values = object : NumericDocValues() {
            private var doc = -1
            override fun docID(): Int = doc
            override fun nextDoc(): Int {
                doc = if (doc + 1 < rawVals.size) doc + 1 else DocIdSetIterator.NO_MORE_DOCS
                return doc
            }
            override fun advance(target: Int): Int {
                doc = if (target < rawVals.size) target else DocIdSetIterator.NO_MORE_DOCS
                return doc
            }
            override fun cost(): Long = rawVals.size.toLong()
            override fun advanceExact(target: Int): Boolean {
                if (target !in rawVals.indices) return false
                doc = target
                return true
            }
            override fun longValue(): Long = rawVals[doc]
        }
        val skipper = object : DocValuesSkipper() {
            private var blk = 0
            private val mins = intArrayOf(0, 2)
            private val maxs = intArrayOf(1, 3)
            private val minVals = longArrayOf(10L, 50L)
            private val maxVals = longArrayOf(12L, 60L)
            override fun advance(target: Int) {
                while (blk < 2 && maxs[blk] < target) blk++
            }
            override fun numLevels(): Int = 1
            override fun minDocID(level: Int): Int = if (blk < 2) mins[blk] else DocIdSetIterator.NO_MORE_DOCS
            override fun maxDocID(level: Int): Int = if (blk < 2) maxs[blk] else DocIdSetIterator.NO_MORE_DOCS
            override fun docCount(level: Int): Int = if (blk < 2) 2 else 0
            override fun minValue(level: Int): Long = minVals[blk]
            override fun maxValue(level: Int): Long = maxVals[blk]
            override fun docCount(): Int = 4
            override fun minValue(): Long = 10L
            override fun maxValue(): Long = 60L
        }

        val skipIt = SkipBlockRangeIterator(skipper, 45L, 65L)
        assertEquals(2, skipIt.nextDoc())
        assertEquals(SkipBlockRangeIterator.Match.YES, skipIt.getMatch())
        assertEquals(4, skipIt.docIDRunEnd())

        val bs = FixedBitSet(4)
        skipIt.intoBitSet(4, bs, 0)
        assertFalse(bs.get(0))
        assertFalse(bs.get(1))
        assertTrue(bs.get(2))
        assertTrue(bs.get(3))

        val dvIt = DocValuesRangeIterator.forRange(values, skipper, 45L, 65L)
        assertTrue(dvIt.approximation().nextDoc() >= 0)

        val executor = TaskExecutor()
        assertEquals(listOf(10, 20), executor.invokeAll(listOf({ 10 }, { 20 })))

        val ms = Multiset<String>()
        ms.add("a")
        ms.add("a")
        ms.add("b")
        assertEquals(3, ms.size)
        assertTrue(ms.remove("a"))
        assertTrue("a" in ms)
        assertEquals(2, ms.size)
        assertTrue(ms.remove("a"))
        assertFalse("a" in ms)
        assertEquals(listOf("b"), ms.toList())

        assertFalse(LongValues.EMPTY.advanceExact(0))
        val lv = object : LongValues() {
            override fun longValue(): Long = 42L
            override fun advanceExact(doc: Int): Boolean = doc == 1
        }
        assertFalse(lv.advanceExact(0))
        assertTrue(lv.advanceExact(1))
        assertEquals(42L, lv.longValue())
    }
}
