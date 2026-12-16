package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchesIterator
import com.oddlyclever.kucene.MemoryIndex
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryVisitor
import com.oddlyclever.kucene.ScoreMode
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.Weight
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFieldVisitor
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.TermVectors
import com.oddlyclever.kucene.store.index.Terms
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class HighlighterParityGapClosureTest {

    private class FakeMatchesIterator(
        private val matches: List<MatchEntry>,
        private val query: Query,
    ) : MatchesIterator {
        data class MatchEntry(
            val startPos: Int,
            val endPos: Int,
            val startOff: Int,
            val endOff: Int,
            val subs: MatchesIterator? = null,
        )

        private var idx = -1

        override fun next(): Boolean {
            if (idx + 1 < matches.size) {
                idx++
                return true
            }
            return false
        }

        override fun startPosition(): Int = matches[idx].startPos
        override fun endPosition(): Int = matches[idx].endPos
        override fun startOffset(): Int = matches[idx].startOff
        override fun endOffset(): Int = matches[idx].endOff
        override fun getSubMatches(): MatchesIterator? = matches[idx].subs
        override fun getQuery(): Query = query
    }

    @Test
    fun positionCheckingMapAndClassicExtractorScorerGapsWork() {
        val map = WeightedSpanTermExtractor.PositionCheckingMap<String>()
        val posSensitive = WeightedSpanTerm(1f, "alpha", positionSensitive = true)
        val nonSensitive = WeightedSpanTerm(1f, "alpha", positionSensitive = false)

        map["alpha"] = nonSensitive
        val overwriting = WeightedSpanTerm(2f, "alpha", positionSensitive = true)
        map["alpha"] = overwriting
        assertFalse(overwriting.positionSensitive)

        val map2 = WeightedSpanTermExtractor.PositionCheckingMap<String>()
        map2["alpha"] = nonSensitive
        map2.putAll(mapOf("alpha" to WeightedSpanTerm(3f, "alpha", positionSensitive = true)))
        assertFalse(map2.getValue("alpha").positionSensitive)

        val extractor = WeightedSpanTermExtractor("body")
        assertFalse(extractor.isCachedTokenStream())
        extractor.wrapIfNotCachingTokenFilter = false
        extractor.getWeightedSpanTerms(TermQuery("body", "alpha"), 1f, StandardAnalyzer.tokenize("body", "alpha"))
        assertTrue(extractor.isCachedTokenStream())

        val queryScorer = QueryScorer(TermQuery("body", "alpha"))
        assertFalse(queryScorer.isUsePayloads())
        queryScorer.usePayloads = true
        assertTrue(queryScorer.isUsePayloads())
        queryScorer.wrapIfNotCachingTokenFilter = false
        assertFalse(queryScorer.wrapIfNotCachingTokenFilter)

        val termScorer = QueryTermScorer(TermQuery("body", "alpha"))
        termScorer.allFragmentsProcessed()
    }

    @Test
    fun tokenSourcesGetAnyTokenStreamAndTermVectorLeafReaderWork() {
        val text = "quick brown fox"
        val mem = MemoryIndex(storeOffsets = true)
        mem.addField("body", text, StandardAnalyzer)
        val memLeaf = mem.asReader().leaves().single().reader
        val tvTerms = memLeaf.terms("body")!!
        val expectedTokens = StandardAnalyzer.tokenize("body", text)

        val tvOnlyReader = TermVectorLeafReader("body", tvTerms)
        assertSame(TermVectors.EMPTY, tvOnlyReader.termVectors())

        val doc = StoredDocument(listOf(StoredFieldEntry("body", StoredValue.Text(text))))
        val leafWithTv = object : FilterLeafReader(memLeaf) {
            override fun termVectors(): TermVectors = object : TermVectors {
                override fun get(docId: Int): Map<String, Terms>? =
                    if (docId == 0) mapOf("body" to tvTerms) else null
            }
        }
        val compositeWithTv = object : IndexReader() {
            override fun leaves(): List<LeafReaderContext> = listOf(LeafReaderContext(leafWithTv, 0, 0))
            override fun doClose() = Unit
        }

        assertEquals(expectedTokens, TokenSources.getAnyTokenStream(leafWithTv, 0, "body", StandardAnalyzer))
        assertEquals(expectedTokens, TokenSources.getAnyTokenStream(leafWithTv, 0, "body", doc, StandardAnalyzer))
        assertEquals(expectedTokens, TokenSources.getAnyTokenStream(compositeWithTv, 0, "body", StandardAnalyzer))
        assertEquals(expectedTokens, TokenSources.getAnyTokenStream(compositeWithTv, 0, "body", doc, StandardAnalyzer))

        // Fallback to stored field text when no term vector exists.
        assertEquals(expectedTokens, TokenSources.getAnyTokenStream(memLeaf, 0, "body", doc, StandardAnalyzer))
        assertEquals(expectedTokens, TokenSources.getAnyTokenStream(mem.asReader(), 0, "body", doc, StandardAnalyzer))

        // Missing stored field without term vector throws IllegalArgumentException (matching Lucene).
        assertFailsWith<IllegalArgumentException> {
            TokenSources.getAnyTokenStream(memLeaf, 0, "missing", doc, StandardAnalyzer)
        }
    }

    @Test
    fun offsetsEnumMatchesIteratorAndWithSubsWork() {
        val simpleIter = FakeMatchesIterator(
            matches = listOf(
                FakeMatchesIterator.MatchEntry(0, 0, 0, 5),
                FakeMatchesIterator.MatchEntry(2, 2, 12, 15),
            ),
            query = TermQuery("body", "alpha"),
        )
        val simpleEnum = OffsetsEnum.OfMatchesIterator(simpleIter) { "alpha" }
        assertEquals(1, simpleEnum.freq())
        assertTrue(simpleEnum.nextPosition())
        assertEquals(0, simpleEnum.startOffset())
        assertEquals(5, simpleEnum.endOffset())
        assertEquals("alpha", simpleEnum.getTerm())
        assertTrue(simpleEnum.nextPosition())
        assertEquals(12, simpleEnum.startOffset())
        assertEquals(15, simpleEnum.endOffset())
        assertFalse(simpleEnum.nextPosition())

        // Parent match [0, 11] with submatches [6, 11] and [0, 5] delivered in startOffset order.
        val parentQuery = TermQuery("body", "parent")
        val subIter = FakeMatchesIterator(
            matches = listOf(
                FakeMatchesIterator.MatchEntry(1, 1, 6, 11),
                FakeMatchesIterator.MatchEntry(0, 0, 0, 5),
            ),
            query = TermQuery("body", "sub"),
        )
        val parentWithSubs = FakeMatchesIterator(
            matches = listOf(
                FakeMatchesIterator.MatchEntry(0, 1, 0, 11, subs = subIter),
                FakeMatchesIterator.MatchEntry(3, 3, 20, 26, subs = null),
            ),
            query = parentQuery,
        )
        val subsEnum = OffsetsEnum.OfMatchesIteratorWithSubs(parentWithSubs)
        val seen = ArrayList<Triple<Int, Int, String?>>()
        while (subsEnum.nextPosition()) {
            seen.add(Triple(subsEnum.startOffset(), subsEnum.endOffset(), subsEnum.getTerm()))
        }
        assertEquals(
            listOf<Triple<Int, Int, String?>>(
                Triple(0, 5, "sub"),
                Triple(6, 11, "sub"),
                Triple(20, 26, "parent"),
            ),
            seen,
        )
    }

    @Test
    fun unifiedHighlighterBuilderGettersSettersLimitedVisitorAndMaskedFieldsWork() {
        assertEquals(524_288, UnifiedHighlighter.DEFAULT_CACHE_CHARS_THRESHOLD)

        val mem = MemoryIndex(storeOffsets = true)
        mem.addField("body", "Quick brown fox jumps.", StandardAnalyzer)
        val searcher = IndexSearcher(mem.asReader())

        val builderNoSearcher = UnifiedHighlighter.builderWithoutSearcher(StandardAnalyzer)
        assertNull(builderNoSearcher.getIndexSearcher())
        assertSame(StandardAnalyzer, builderNoSearcher.getIndexAnalyzer())
        assertNull(builderNoSearcher.getFlags())

        val builder = UnifiedHighlighter.builder(searcher, StandardAnalyzer)
            .withCacheFieldValCharsThreshold(1234)
            .withPassageRelevancyOverSpeed(false)
            .withMaskedFieldsFunc { f -> if (f == "body") setOf("body_exact") else emptySet() }

        assertSame(searcher, builder.getIndexSearcher())
        assertSame(StandardAnalyzer, builder.getIndexAnalyzer())

        val uh = UnifiedHighlighter(builder)
        assertSame(searcher, uh.getIndexSearcher())
        assertSame(StandardAnalyzer, uh.getIndexAnalyzer())
        assertEquals(1234, uh.getCacheFieldValCharsThreshold())
        // WEIGHT_MATCHES drops when PASSAGE_RELEVANCY_OVER_SPEED is false.
        assertFalse(HighlightFlag.PASSAGE_RELEVANCY_OVER_SPEED in uh.getFlags())
        assertFalse(HighlightFlag.WEIGHT_MATCHES in uh.getFlags())

        uh.setPassageRelevancyOverSpeed(true)
        assertTrue(HighlightFlag.PASSAGE_RELEVANCY_OVER_SPEED in uh.getFlags())
        assertTrue(HighlightFlag.WEIGHT_MATCHES in uh.getFlags())

        uh.setCacheFieldValCharsThreshold(4096)
        assertEquals(4096, uh.getCacheFieldValCharsThreshold())

        uh.setBreakIterator { WholeBreakIterator() }
        val maskedResult = uh.highlightWithoutSearcher(
            field = "body",
            query = TermQuery("body_exact", "fox"),
            content = "First sentence. Second sentence mentions fox.",
        )
        assertEquals("First sentence. Second sentence mentions <b>fox</b>.", maskedResult)

        // LimitedStoredFieldVisitor: sorted fields, STOP on single-field budget exhaustion, multi-value join.
        val singleVisitor = UnifiedHighlighter.LimitedStoredFieldVisitor(arrayOf("body"), '\u0000', 5)
        val bodyInfo = FieldInfo("body", 0)
        assertEquals(StoredFieldVisitor.Status.YES, singleVisitor.needsField(bodyInfo))
        singleVisitor.stringField(bodyInfo, "abcdefgh")
        assertEquals("abcde", singleVisitor.getValuesByField()[0]?.toString())
        assertEquals(StoredFieldVisitor.Status.STOP, singleVisitor.needsField(bodyInfo))
        singleVisitor.init()
        assertNull(singleVisitor.getValuesByField()[0])

        val multiVisitor = UnifiedHighlighter.LimitedStoredFieldVisitor(arrayOf("alpha", "body"), '|', 10)
        val alphaInfo = FieldInfo("alpha", 0)
        val zedInfo = FieldInfo("zed", 1)
        assertEquals(StoredFieldVisitor.Status.NO, multiVisitor.needsField(zedInfo))
        assertEquals(StoredFieldVisitor.Status.YES, multiVisitor.needsField(alphaInfo))
        multiVisitor.stringField(alphaInfo, "one")
        assertEquals(StoredFieldVisitor.Status.YES, multiVisitor.needsField(alphaInfo))
        multiVisitor.stringField(alphaInfo, "two3456789")
        assertEquals("one|two345", multiVisitor.getValuesByField()[0]?.toString())
        assertEquals(StoredFieldVisitor.Status.NO, multiVisitor.needsField(alphaInfo))
    }

    @Test
    fun scoreComparatorAndConsumeTermsMatchingWork() {
        val f1 = FieldFragList.WeightedFragInfo(20, 30, mutableListOf(), 2.0f)
        val f2 = FieldFragList.WeightedFragInfo(5, 15, mutableListOf(), 2.0f)
        val f3 = FieldFragList.WeightedFragInfo(10, 20, mutableListOf(), 5.0f)
        val sorted = listOf(f1, f2, f3).sortedWith(ScoreOrderFragmentsBuilder.ScoreComparator())
        assertEquals(listOf(5.0f to 10, 2.0f to 5, 2.0f to 20), sorted.map { it.totalBoost to it.startOffset })

        val customMatchingQuery = object : Query {
            override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
                error("not needed for highlighting")

            override fun visit(visitor: QueryVisitor) {
                if (visitor.acceptField("body")) {
                    visitor.consumeTermsMatching(this, "body") { term -> term.startsWith("hel") }
                }
            }

            override fun toString(): String = "CustomPrefix(body:hel*)"
        }

        val automata = MultiTermHighlighting.extractAutomata(customMatchingQuery, { it == "body" })
        assertEquals(1, automata.size)
        assertTrue(automata[0].match("hello"))
        assertFalse(automata[0].match("world"))

        assertEquals("<b>hello</b> world", Highlighter().highlight("body", "hello world", customMatchingQuery))
        val uhNoSearcher = UnifiedHighlighter.builderWithoutSearcher(StandardAnalyzer).build()
        assertEquals("<b>hello</b> world", uhNoSearcher.highlightWithoutSearcher("body", customMatchingQuery, "hello world"))
    }
}
