package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.FieldMaskingSpanQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.MemoryIndex
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.SpanMultiTermQueryWrapper
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.FilterTerms
import com.oddlyclever.kucene.store.index.TermVectors
import com.oddlyclever.kucene.store.index.Terms
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HighlighterCompletionTest {

    @Test
    fun tokenStreamFromTermVectorAndTokenSourcesWork() {
        val text = "quick brown fox jumps over the lazy brown dog"
        val memIdx = MemoryIndex(storeOffsets = true)
        memIdx.addField("body", text, StandardAnalyzer)
        val leaf = memIdx.asReader().leaves().single().reader
        val tvTerms = leaf.terms("body")!!

        val ts = TokenStreamFromTermVector(tvTerms)
        val tokens = ts.tokens()
        assertEquals(StandardAnalyzer.tokenize("body", text), tokens)

        // Verify reset() and incrementToken() replay identically
        val replayed = ArrayList<String>()
        while (ts.incrementToken()) {
            replayed.add("${ts.currentToken()!!.term}@${ts.currentToken()!!.startOffset}:${ts.currentPositionIncrement()}")
        }
        ts.reset()
        val replayed2 = ArrayList<String>()
        while (ts.incrementToken()) {
            replayed2.add("${ts.currentToken()!!.term}@${ts.currentToken()!!.startOffset}:${ts.currentPositionIncrement()}")
        }
        assertEquals(replayed, replayed2)
        assertTrue(replayed.first().startsWith("quick@0:1"))

        // maxStartOffset truncates tokens past cutoff
        val truncated = TokenStreamFromTermVector(tvTerms, maxStartOffset = 15).tokens()
        assertTrue(truncated.all { it.startOffset <= 15 })
        assertTrue(truncated.any { it.term == "fox" })
        assertFalse(truncated.any { it.term == "dog" })

        // Offsets-only vector without positions assigns grouped positions
        val offsetsOnlyTerms = object : FilterTerms(tvTerms) {
            override fun hasPositions(): Boolean = false
        }
        val offsetsOnlyTokens = TokenStreamFromTermVector(offsetsOnlyTerms).tokens()
        assertEquals(tokens.map { it.term }, offsetsOnlyTokens.map { it.term })

        // Neither positions nor offsets must throw
        val bareTerms = object : FilterTerms(tvTerms) {
            override fun hasPositions(): Boolean = false
            override fun hasOffsets(): Boolean = false
        }
        assertFailsWith<IllegalArgumentException> {
            TokenStreamFromTermVector(bareTerms)
        }

        // TokenSources resolution & fallback
        assertNull(TokenSources.getTermVectorTokenStreamOrNull("body", null))
        assertNull(TokenSources.getTermVectorTokenStreamOrNull("missing", mapOf("body" to tvTerms)))
        val tvMap = mapOf("body" to tvTerms)
        assertEquals(tokens, TokenSources.getTokenStream("body", tvMap, "ignored", StandardAnalyzer))
        assertEquals(
            StandardAnalyzer.tokenize("body", "fallback text"),
            TokenSources.getTokenStream("body", null, "fallback text", StandardAnalyzer),
        )

        val tvReader = object : FilterLeafReader(leaf) {
            override fun termVectors(): TermVectors = object : TermVectors {
                override fun get(docId: Int): Map<String, Terms>? = if (docId == 0) tvMap else null
            }
        }
        assertEquals(tokens, TokenSources.getTokenStream(tvReader, 0, "body", StandardAnalyzer))
        assertEquals(tokens.size, TokenSources.getTokenStreamWithOffsets(tvReader, 0, "body")?.tokens()?.size)
    }

    @Test
    fun weightedSpanTermExtractorMultiTermAndPhraseHelperWork() {
        val text = "alpha quick brown fox beta quick green fox"
        val tokens = StandardAnalyzer.tokenize("body", text)

        val query = BooleanQuery(
            listOf(
                BooleanClause(BoostQuery(TermQuery("body", "alpha"), 2.0f), Occur.Should),
                BooleanClause(TermQuery("body", "ignored"), Occur.MustNot),
                BooleanClause(PhraseQuery("body", listOf("quick", "brown")), Occur.Should),
                BooleanClause(PrefixQuery("body", "gr"), Occur.Should),
            ),
        )

        val extractor = WeightedSpanTermExtractor("body")
        val extracted = extractor.getWeightedSpanTerms(query, 1.0f, tokens)
        assertEquals(2.0f, extracted["alpha"]?.weight)
        assertFalse(extracted["alpha"]!!.positionSensitive)
        assertNull(extracted["ignored"])
        assertTrue(extracted["quick"]!!.positionSensitive)
        assertTrue(extracted["quick"]!!.checkPosition(1))
        assertFalse(extracted["quick"]!!.checkPosition(5))
        assertTrue("green" in extracted)

        extractor.expandMultiTermQuery = false
        val withoutMtq = extractor.getWeightedSpanTerms(PrefixQuery("body", "gr"), 1.0f, tokens)
        assertTrue(withoutMtq.isEmpty())

        val spanQuery = SpanNearQuery(
            listOf(
                FieldMaskingSpanQuery(SpanTermQuery("other", "a"), "body"),
                SpanMultiTermQueryWrapper(WildcardQuery("body", "g*")),
            ),
            slop = 1,
            inOrder = true,
        )
        assertTrue(MultiTermHighlighting.canExtractAutomataFromLeafQuery(PrefixQuery("body", "a")))
        assertFalse(MultiTermHighlighting.canExtractAutomataFromLeafQuery(TermQuery("body", "a")))
        val mtqOutside = MultiTermHighlighting.extractAutomata(spanQuery, { it == "body" }, lookInSpan = false)
        val mtqInside = MultiTermHighlighting.extractAutomata(spanQuery, { it == "body" }, lookInSpan = true)
        assertEquals(0, mtqOutside.size)
        assertEquals(1, mtqInside.size)
        assertTrue(mtqInside[0].match("green"))
        assertFalse(mtqInside[0].match("brown"))

        val helper = PhraseHelper(query, "body")
        assertTrue(helper.hasPositionSensitivity())
        assertEquals(listOf("alpha"), helper.getAllPositionInsensitiveTerms())
        assertEquals(1, helper.getSpanQueries().size)
    }

    @Test
    fun allOffsetStrategiesProduceExpectedPassages() {
        val text = "The quick brown fox jumps over the lazy brown dog."
        val baseMem = MemoryIndex(storeOffsets = true).apply {
            addField("body", text, StandardAnalyzer)
            addField("title", "quick summary", StandardAnalyzer)
        }
        val baseLeaf = baseMem.asReader().leaves().single().reader
        val tvTerms = baseLeaf.terms("body")!!
        val tvLeaf = object : FilterLeafReader(baseLeaf) {
            override fun termVectors(): TermVectors = object : TermVectors {
                override fun get(docId: Int): Map<String, Terms>? =
                    if (docId == 0) mapOf("body" to tvTerms) else null
            }
        }

        // 1. TokenStreamOffsetStrategy
        val tsComponents = UHComponents(
            field = "body",
            fieldMatcher = { it == "body" },
            query = PrefixQuery("body", "qui"),
            terms = listOf("fox"),
            automata = MultiTermHighlighting.extractAutomata(PrefixQuery("body", "qui"), { it == "body" }),
        )
        val tsStrategy = TokenStreamOffsetStrategy(tsComponents, StandardAnalyzer)
        assertEquals(OffsetSource.ANALYSIS, tsStrategy.offsetSource)
        val tsOffsets = tsStrategy.getOffsetsEnum(baseLeaf, 0, text)
        val tsHits = collectOffsets(tsOffsets)
        assertEquals(listOf("PrefixQuery(field=body, prefix=qui)" to (4 to 9), "fox" to (16 to 19)), tsHits)

        // 2. MemoryIndexOffsetStrategy with phrase query + gap preservation
        val phraseQuery = PhraseQuery("body", listOf("quick", "brown"))
        val phraseHelper = PhraseHelper(phraseQuery, "body")
        val memComponents = UHComponents(
            field = "body",
            fieldMatcher = { it == "body" },
            query = phraseQuery,
            terms = emptyList(),
            phraseHelper = phraseHelper,
        )
        val memStrategy = MemoryIndexOffsetStrategy(memComponents, StandardAnalyzer)
        val memHits = collectOffsets(memStrategy.getOffsetsEnum(baseLeaf, 0, text))
        assertEquals(listOf(4 to 15), memHits.map { it.second })

        // 3. TermVectorOffsetStrategy
        val tvStrategy = TermVectorOffsetStrategy(tsComponents)
        assertEquals(OffsetSource.TERM_VECTORS, tvStrategy.offsetSource)
        assertEquals(
            listOf("PrefixQuery(field=body, prefix=qui)" to (4 to 9), "fox" to (16 to 19)),
            collectOffsets(tvStrategy.getOffsetsEnum(tvLeaf, 0, text)).map { (t, span) ->
                (if (t?.startsWith("PrefixQuery") == true) "PrefixQuery(field=body, prefix=qui)" else t) to span
            },
        )

        // 4. PostingsWithTermVectorsOffsetStrategy
        val ptvStrategy = PostingsWithTermVectorsOffsetStrategy(tsComponents)
        assertEquals(OffsetSource.POSTINGS_WITH_TERM_VECTORS, ptvStrategy.offsetSource)
        assertEquals(
            listOf("PrefixQuery(field=body, prefix=qui)" to (4 to 9), "fox" to (16 to 19)),
            collectOffsets(ptvStrategy.getOffsetsEnum(tvLeaf, 0, text)).map { (t, span) ->
                (if (t?.startsWith("PrefixQuery") == true) "PrefixQuery(field=body, prefix=qui)" else t) to span
            },
        )

        // 5. MultiFieldsOffsetStrategy
        val titleComponents = UHComponents(
            field = "title",
            fieldMatcher = { it == "title" },
            query = TermQuery("title", "summary"),
            terms = listOf("summary"),
        )
        val multi = MultiFieldsOffsetStrategy(
            listOf(
                PostingsOffsetStrategy(tsComponents),
                PostingsOffsetStrategy(titleComponents),
            ),
        )
        assertFailsWith<IllegalStateException> { multi.field }
        assertEquals(OffsetSource.POSTINGS, multi.offsetSource)
        val multiHits = collectOffsets(multi.getOffsetsEnum(baseLeaf, 0, text))
        assertEquals(
            setOf("fox", "summary", "qui"),
            multiHits.mapNotNull { it.first }.map { if (it.startsWith("PrefixQuery")) "qui" else it }.toSet(),
        )

        val scorer: Scorer = QueryScorer(TermQuery("body", "fox"), "body")
        val highlighted = ClassicHighlighter(scorer).getBestFragment(
            baseLeaf.terms("body")?.let { TokenStreamFromTermVector(it).tokens() } ?: emptyList(),
            text,
        )
        assertTrue(highlighted?.contains("fox") == true)
    }

    private fun collectOffsets(oe: OffsetsEnum): List<Pair<String?, Pair<Int, Int>>> {
        val out = ArrayList<Pair<String?, Pair<Int, Int>>>()
        oe.use {
            while (it.nextPosition()) {
                out.add(it.getTerm() to (it.startOffset() to it.endOffset()))
            }
        }
        return out
    }
}
