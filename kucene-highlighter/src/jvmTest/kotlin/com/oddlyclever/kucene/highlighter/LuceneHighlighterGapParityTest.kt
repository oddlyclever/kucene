package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchesIterator
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.StoredFieldVisitor
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchesIterator as LuceneMatchesIterator
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.highlight.QueryScorer as LuceneQueryScorer
import org.apache.lucene.search.highlight.QueryTermScorer as LuceneQueryTermScorer
import org.apache.lucene.search.highlight.TokenSources as LuceneTokenSources
import org.apache.lucene.search.highlight.WeightedSpanTerm as LuceneWeightedSpanTerm
import org.apache.lucene.search.highlight.WeightedSpanTermExtractor as LuceneWeightedSpanTermExtractor
import org.apache.lucene.search.uhighlight.OffsetsEnum as LuceneOffsetsEnum
import org.apache.lucene.search.uhighlight.UnifiedHighlighter as LuceneUnifiedHighlighter
import org.apache.lucene.search.uhighlight.WholeBreakIterator as LuceneWholeBreakIterator
import org.apache.lucene.search.vectorhighlight.FieldFragList.WeightedFragInfo as LuceneWeightedFragInfo
import org.apache.lucene.search.vectorhighlight.ScoreOrderFragmentsBuilder as LuceneScoreOrderFragmentsBuilder
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LuceneHighlighterGapParityTest {

    @Test
    fun tokenSourcesGetAnyTokenStreamMatchesLucene106() {
        val text = "Quick brown fox jumps over lazy dog"
        val luceneAnalyzer = LuceneStandardAnalyzer()
        val kIndex = InMemoryIndex().apply {
            addDocument(Document.of(TextField("body", text, stored = true)))
        }
        val kReader = kIndex.asReader()
        val kStoredDoc = kReader.storedFields().document(0)

        ByteBuffersDirectory().use { dir ->
            val tvType = FieldType(LuceneTextField.TYPE_STORED).apply {
                setIndexOptions(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
                setStoreTermVectors(true)
                setStoreTermVectorPositions(true)
                setStoreTermVectorOffsets(true)
                freeze()
            }
            IndexWriter(dir, IndexWriterConfig(luceneAnalyzer)).use { iw ->
                iw.addDocument(
                    LuceneDocument().apply {
                        add(LuceneField("body", text, tvType))
                        add(LuceneField("fallback", text, LuceneTextField.TYPE_STORED))
                    },
                )
                iw.commit()
            }
            DirectoryReader.open(dir).use { lReader ->
                fun drainLuceneTerms(ts: org.apache.lucene.analysis.TokenStream): List<Triple<String, Int, Int>> {
                    val termAttr = ts.addAttribute(org.apache.lucene.analysis.tokenattributes.CharTermAttribute::class.java)
                    val offAttr = ts.addAttribute(org.apache.lucene.analysis.tokenattributes.OffsetAttribute::class.java)
                    val out = ArrayList<Triple<String, Int, Int>>()
                    ts.use {
                        it.reset()
                        while (it.incrementToken()) {
                            out.add(Triple(termAttr.toString(), offAttr.startOffset(), offAttr.endOffset()))
                        }
                        it.end()
                    }
                    return out
                }

                // 1) Stored doc fallback parity ("fallback" has no term vector)
                val lDoc0 = lReader.storedFields().document(0)
                val lTokensFromDoc = drainLuceneTerms(LuceneTokenSources.getAnyTokenStream(lReader, 0, "fallback", lDoc0, luceneAnalyzer))
                val kTokensFromDoc = TokenSources.getAnyTokenStream(kReader, 0, "body", kStoredDoc, StandardAnalyzer)
                    .map { Triple(it.term, it.startOffset, it.endOffset) }
                assertEquals(lTokensFromDoc, kTokensFromDoc)

                // 2) Reader-only overload parity
                val lTokensFromReader = drainLuceneTerms(LuceneTokenSources.getAnyTokenStream(lReader, 0, "body", luceneAnalyzer))
                val kTokensFromReader = TokenSources.getAnyTokenStream(kReader, 0, "body", StandardAnalyzer)
                    .map { Triple(it.term, it.startOffset, it.endOffset) }
                assertEquals(lTokensFromReader, kTokensFromReader)

                // 3) Missing field exception parity
                assertFailsWith<IllegalArgumentException> {
                    LuceneTokenSources.getAnyTokenStream(lReader, 0, "missing", lDoc0, luceneAnalyzer)
                }
                assertFailsWith<IllegalArgumentException> {
                    TokenSources.getAnyTokenStream(kReader, 0, "missing", kStoredDoc, StandardAnalyzer)
                }
            }
        }
    }

    @Test
    fun positionCheckingMapQueryScorerAndScoreComparatorMatchLucene106() {
        // PositionCheckingMap parity (protected nested class in Lucene)
        val mapClass = Class.forName(
            "org.apache.lucene.search.highlight.WeightedSpanTermExtractor\$PositionCheckingMap",
        )
        @Suppress("UNCHECKED_CAST")
        val lMap = mapClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance() as MutableMap<String, LuceneWeightedSpanTerm>
        val kMap = WeightedSpanTermExtractor.PositionCheckingMap<String>()

        val lNonSens = LuceneWeightedSpanTerm(1f, "fox", false)
        val lSens = LuceneWeightedSpanTerm(2f, "fox", true)
        lMap["fox"] = lNonSens
        lMap["fox"] = lSens

        val kNonSens = WeightedSpanTerm(1f, "fox", positionSensitive = false)
        val kSens = WeightedSpanTerm(2f, "fox", positionSensitive = true)
        kMap["fox"] = kNonSens
        kMap["fox"] = kSens

        assertEquals(lSens.isPositionSensitive, kSens.positionSensitive)
        assertFalse(kSens.positionSensitive)

        // QueryScorer / QueryTermScorer parity
        val lQs = LuceneQueryScorer(LuceneTermQuery(LuceneTerm("body", "fox")))
        val kQs = QueryScorer(TermQuery("body", "fox"))
        assertEquals(lQs.isUsePayloads, kQs.isUsePayloads())
        lQs.isUsePayloads = true
        kQs.usePayloads = true
        assertEquals(lQs.isUsePayloads, kQs.isUsePayloads())
        lQs.setWrapIfNotCachingTokenFilter(false)
        kQs.wrapIfNotCachingTokenFilter = false
        assertFalse(kQs.wrapIfNotCachingTokenFilter)

        val lQts = LuceneQueryTermScorer(LuceneTermQuery(LuceneTerm("body", "fox")))
        val kQts = QueryTermScorer(TermQuery("body", "fox"))
        lQts.allFragmentsProcessed()
        kQts.allFragmentsProcessed()

        // ScoreOrderFragmentsBuilder.ScoreComparator parity
        val lComparator = LuceneScoreOrderFragmentsBuilder.ScoreComparator()
        val kComparator = ScoreOrderFragmentsBuilder.ScoreComparator()
        val lFrags = listOf(
            LuceneWeightedFragInfo(20, 30, emptyList(), 2.0f),
            LuceneWeightedFragInfo(5, 15, emptyList(), 2.0f),
            LuceneWeightedFragInfo(10, 20, emptyList(), 5.0f),
        ).sortedWith(lComparator)
        val kFrags = listOf(
            FieldFragList.WeightedFragInfo(20, 30, mutableListOf(), 2.0f),
            FieldFragList.WeightedFragInfo(5, 15, mutableListOf(), 2.0f),
            FieldFragList.WeightedFragInfo(10, 20, mutableListOf(), 5.0f),
        ).sortedWith(kComparator)
        assertEquals(
            lFrags.map { it.totalBoost to it.startOffset },
            kFrags.map { it.totalBoost to it.startOffset },
        )
    }

    @Test
    fun offsetsEnumMatchesIteratorAndWithSubsMatchLucene106() {
        val lLeafQ = LuceneTermQuery(LuceneTerm("body", "leaf"))
        val lParentQ = LuceneTermQuery(LuceneTerm("body", "parent"))
        val kLeafQ = TermQuery("body", "leaf")
        val kParentQ = TermQuery("body", "parent")

        fun makeLuceneIter(
            spans: List<Triple<Int, Int, LuceneMatchesIterator?>>,
            q: LuceneQuery,
        ): LuceneMatchesIterator = object : LuceneMatchesIterator {
            var idx = -1
            override fun next(): Boolean = if (idx + 1 < spans.size) { idx++; true } else false
            override fun startPosition(): Int = idx
            override fun endPosition(): Int = idx
            override fun startOffset(): Int = spans[idx].first
            override fun endOffset(): Int = spans[idx].second
            override fun getSubMatches(): LuceneMatchesIterator? = spans[idx].third
            override fun getQuery(): LuceneQuery = q
        }

        fun makeKuceneIter(
            spans: List<Triple<Int, Int, MatchesIterator?>>,
            q: com.oddlyclever.kucene.Query,
        ): MatchesIterator = object : MatchesIterator {
            var idx = -1
            override fun next(): Boolean = if (idx + 1 < spans.size) { idx++; true } else false
            override fun startPosition(): Int = idx
            override fun endPosition(): Int = idx
            override fun startOffset(): Int = spans[idx].first
            override fun endOffset(): Int = spans[idx].second
            override fun getSubMatches(): MatchesIterator? = spans[idx].third
            override fun getQuery(): com.oddlyclever.kucene.Query = q
        }

        val lFlat = LuceneOffsetsEnum.OfMatchesIterator(
            makeLuceneIter(listOf(Triple(0, 4, null), Triple(10, 14, null)), lLeafQ),
        ) { BytesRef("leaf") }
        val kFlat = OffsetsEnum.OfMatchesIterator(
            makeKuceneIter(listOf(Triple(0, 4, null), Triple(10, 14, null)), kLeafQ),
        ) { "leaf" }
        while (lFlat.nextPosition()) {
            assertTrue(kFlat.nextPosition())
            assertEquals(lFlat.startOffset(), kFlat.startOffset())
            assertEquals(lFlat.endOffset(), kFlat.endOffset())
            assertEquals(lFlat.term.utf8ToString(), kFlat.getTerm())
            assertEquals(lFlat.freq(), kFlat.freq())
        }
        assertFalse(kFlat.nextPosition())

        val lWithSubs = LuceneOffsetsEnum.OfMatchesIteratorWithSubs(
            makeLuceneIter(
                listOf(
                    Triple(0, 12, makeLuceneIter(listOf(Triple(7, 12, null), Triple(0, 4, null)), lLeafQ)),
                    Triple(20, 26, null),
                ),
                lParentQ,
            ),
        )
        val kWithSubs = OffsetsEnum.OfMatchesIteratorWithSubs(
            makeKuceneIter(
                listOf(
                    Triple(0, 12, makeKuceneIter(listOf(Triple(7, 12, null), Triple(0, 4, null)), kLeafQ)),
                    Triple(20, 26, null),
                ),
                kParentQ,
            ),
        )
        val lOut = ArrayList<Triple<Int, Int, String?>>()
        val kOut = ArrayList<Triple<Int, Int, String?>>()
        while (lWithSubs.nextPosition()) {
            lOut.add(Triple(lWithSubs.startOffset(), lWithSubs.endOffset(), lWithSubs.term.utf8ToString()))
        }
        while (kWithSubs.nextPosition()) {
            kOut.add(Triple(kWithSubs.startOffset(), kWithSubs.endOffset(), kWithSubs.getTerm()))
        }
        assertEquals(lOut, kOut)
    }

    @Test
    fun unifiedHighlighterBuilderSettersLimitedVisitorAndMaskedFieldsMatchLucene106() {
        assertEquals(LuceneUnifiedHighlighter.DEFAULT_CACHE_CHARS_THRESHOLD, UnifiedHighlighter.DEFAULT_CACHE_CHARS_THRESHOLD)

        val lAnalyzer = LuceneStandardAnalyzer()
        val kIndex = InMemoryIndex().apply {
            addDocument(
                Document.of(
                    TextField("body", "The quick brown fox jumps over the lazy dog", stored = true),
                    TextField("body_exact", "fox", stored = false),
                ),
            )
        }
        val kSearcher = IndexSearcher(kIndex.asReader())

        ByteBuffersDirectory().use { dir ->
            val offsetsType = FieldType(LuceneTextField.TYPE_STORED).apply {
                setIndexOptions(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
                freeze()
            }
            IndexWriter(dir, IndexWriterConfig(lAnalyzer)).use { iw ->
                iw.addDocument(
                    LuceneDocument().apply {
                        add(LuceneField("body", "The quick brown fox jumps over the lazy dog", offsetsType))
                        add(LuceneField("body_exact", "The quick brown fox jumps over the lazy dog", offsetsType))
                    },
                )
                iw.commit()
            }
            DirectoryReader.open(dir).use { lReader ->
                val lSearcher = LuceneIndexSearcher(lReader)

                val lBuilderNoSearcher = LuceneUnifiedHighlighter.builderWithoutSearcher(lAnalyzer)
                val kBuilderNoSearcher = UnifiedHighlighter.builderWithoutSearcher(StandardAnalyzer)
                assertNull(lBuilderNoSearcher.indexSearcher)
                assertNull(kBuilderNoSearcher.getIndexSearcher())
                assertSame(lAnalyzer, lBuilderNoSearcher.indexAnalyzer)
                assertSame(StandardAnalyzer, kBuilderNoSearcher.getIndexAnalyzer())

                val lUh = LuceneUnifiedHighlighter.builder(lSearcher, lAnalyzer)
                    .withPassageRelevancyOverSpeed(false)
                    .withCacheFieldValCharsThreshold(2048)
                    .withMaskedFieldsFunc { f -> if (f == "body") setOf("body_exact") else emptySet() }
                    .build()
                val kUh = UnifiedHighlighter.builder(kSearcher, StandardAnalyzer)
                    .withPassageRelevancyOverSpeed(false)
                    .withCacheFieldValCharsThreshold(2048)
                    .withMaskedFieldsFunc { f -> if (f == "body") setOf("body_exact") else emptySet() }
                    .build()

                assertEquals(lUh.cacheFieldValCharsThreshold, kUh.getCacheFieldValCharsThreshold())
                assertSame(lSearcher, lUh.indexSearcher)
                assertSame(kSearcher, kUh.getIndexSearcher())

                // Flag parity when PASSAGE_RELEVANCY_OVER_SPEED = false drops WEIGHT_MATCHES
                assertEquals(
                    listOf(HighlightFlag.MULTI_TERM_QUERY.name, HighlightFlag.PHRASES.name),
                    kUh.getFlags().map { it.name }.sorted(),
                )

                val lMaskedQ = LuceneTermQuery(LuceneTerm("body_exact", "fox"))
                val lTopDocs = lSearcher.search(lMaskedQ, 5)
                val lHighlighted = lUh.highlight("body", lMaskedQ, lTopDocs).single()

                val kMaskedQ = TermQuery("body_exact", "fox")
                val kTopDocs = kSearcher.search(kMaskedQ, 5)
                val kHighlighted = kUh.highlight("body", kMaskedQ, kTopDocs).single()
                assertEquals(lHighlighted, kHighlighted)

                // Dynamic setters parity
                lUh.setBreakIterator { LuceneWholeBreakIterator() }
                kUh.setBreakIterator { WholeBreakIterator() }
                lUh.setCacheFieldValCharsThreshold(4096)
                kUh.setCacheFieldValCharsThreshold(4096)
                assertEquals(lUh.cacheFieldValCharsThreshold, kUh.getCacheFieldValCharsThreshold())
                assertEquals(
                    lUh.highlight("body", lMaskedQ, lTopDocs).single(),
                    kUh.highlight("body", kMaskedQ, kTopDocs).single(),
                )

                // LimitedStoredFieldVisitor parity via Lucene's protected nested class
                val visitorClass = Class.forName(
                    "org.apache.lucene.search.uhighlight.UnifiedHighlighter\$LimitedStoredFieldVisitor",
                )
                val ctor: Constructor<*> = visitorClass.getDeclaredConstructor(
                    Array<String>::class.java,
                    Char::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                ).apply { isAccessible = true }
                val initMethod: Method = visitorClass.getDeclaredMethod("init").apply { isAccessible = true }
                val getValsMethod: Method = visitorClass.getDeclaredMethod("getValuesByField").apply { isAccessible = true }

                val lVisitor = ctor.newInstance(arrayOf("alpha", "body"), '|', 10) as org.apache.lucene.index.StoredFieldVisitor
                initMethod.invoke(lVisitor)
                val kVisitor = UnifiedHighlighter.LimitedStoredFieldVisitor(arrayOf("alpha", "body"), '|', 10)

                val lFieldInfo = lReader.leaves().single().reader().fieldInfos.fieldInfo("body")!!
                val kFieldInfo = FieldInfo("body", 0)
                assertEquals(lVisitor.needsField(lFieldInfo).name, kVisitor.needsField(kFieldInfo).name)
                lVisitor.stringField(lFieldInfo, "hello")
                kVisitor.stringField(kFieldInfo, "hello")
                lVisitor.stringField(lFieldInfo, "worldwide")
                kVisitor.stringField(kFieldInfo, "worldwide")
                val lVals = getValsMethod.invoke(lVisitor) as Array<*>
                assertEquals(lVals[1]?.toString(), kVisitor.getValuesByField()[1]?.toString())
                assertEquals(StoredFieldVisitor.Status.NO.name, kVisitor.needsField(kFieldInfo).name)
                assertEquals(lVisitor.needsField(lFieldInfo).name, kVisitor.needsField(kFieldInfo).name)
            }
        }
    }
}
