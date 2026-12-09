package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.apache.lucene10.Lucene10IndexReader
import com.oddlyclever.kucene.apache.lucene10.asStoreReader
import com.oddlyclever.kucene.store.MMapDirectory
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.TermVectors
import com.oddlyclever.kucene.store.index.Terms
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.FieldType
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.highlight.TokenSources as LuceneTokenSources
import org.apache.lucene.search.highlight.TokenStreamFromTermVector as LuceneTokenStreamFromTermVector
import org.apache.lucene.search.highlight.WeightedSpanTermExtractor as LuceneWeightedSpanTermExtractor
import org.apache.lucene.search.uhighlight.LabelledCharArrayMatcher as LuceneLabelledCharArrayMatcher
import org.apache.lucene.search.uhighlight.MemoryIndexOffsetStrategy as LuceneMemoryIndexOffsetStrategy
import org.apache.lucene.search.uhighlight.MultiFieldsOffsetStrategy as LuceneMultiFieldsOffsetStrategy
import org.apache.lucene.search.uhighlight.OffsetsEnum as LuceneOffsetsEnum
import org.apache.lucene.search.uhighlight.PhraseHelper as LucenePhraseHelper
import org.apache.lucene.search.uhighlight.PostingsWithTermVectorsOffsetStrategy as LucenePostingsWithTermVectorsOffsetStrategy
import org.apache.lucene.search.uhighlight.TermVectorOffsetStrategy as LuceneTermVectorOffsetStrategy
import org.apache.lucene.search.uhighlight.TokenStreamOffsetStrategy as LuceneTokenStreamOffsetStrategy
import org.apache.lucene.search.uhighlight.UHComponents as LuceneUHComponents
import org.apache.lucene.search.uhighlight.UnifiedHighlighter as LuceneUnifiedHighlighter
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.automaton.CompiledAutomaton
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneHighlighterStrategiesParityTest {

    private fun luceneTvFieldType(): FieldType = FieldType().apply {
        setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
        setStored(true)
        setStoreTermVectors(true)
        setStoreTermVectorPositions(true)
        setStoreTermVectorOffsets(true)
        freeze()
    }

    @Test
    fun tokenStreamFromTermVectorAndTokenSourcesMatchLucene106() {
        val text = "Quick brown fox jumps over the lazy brown dog near quick river"
        val tempDir = Files.createTempDirectory("kucene-tv-parity")
        try {
            FSDirectory.open(tempDir).use { dir ->
                IndexWriter(dir, IndexWriterConfig(LuceneStandardAnalyzer())).use { w ->
                    w.addDocument(LuceneDocument().apply {
                        add(LuceneField("body", text, luceneTvFieldType()))
                    })
                }
            }

            FSDirectory.open(tempDir).use { dir ->
                DirectoryReader.open(dir).use { lReader ->
                    Lucene10IndexReader.open(MMapDirectory(tempDir)).use { kBase ->
                        val lTv = lReader.termVectors().get(0, "body")!!
                        // Compare via MemoryIndex + direct Lucene TokenStreamFromTermVector on same Lucene TV terms
                        val lTs = LuceneTokenStreamFromTermVector(lTv, -1)
                        val lTokens = drainLuceneTokenStream(lTs)

                        val kMem = com.oddlyclever.kucene.MemoryIndex(storeOffsets = true)
                        kMem.addField("body", text, StandardAnalyzer)
                        val kTv = kMem.asReader().leaves().single().reader.terms("body")!!
                        val kTs = TokenStreamFromTermVector(kTv, -1)
                        val kTokens = drainKuceneTvStream(kTs)
                        assertEquals(lTokens, kTokens)

                        // Cutoff at maxStartOffset = 25
                        val lCut = drainLuceneTokenStream(
                            LuceneTokenSources.getTokenStream("body", lReader.termVectors().get(0), text, LuceneStandardAnalyzer(), 25),
                        )
                        val kCut = TokenSources.getTokenStream(
                            "body",
                            mapOf("body" to kTv),
                            text,
                            StandardAnalyzer,
                            maxStartOffset = 25,
                        ).map { Triple(it.term, it.startOffset, it.endOffset) }
                        assertEquals(lCut.map { Triple(it.first, it.second.first, it.second.second) }, kCut)

                        // Verify Lucene10IndexReader stored field fallback in TokenSources
                        val kLeaf = kBase.asStoreReader().leaves().single().reader
                        val kFallback = TokenSources.getTokenStream(kLeaf, 0, "body", StandardAnalyzer)
                        assertEquals(lTokens.map { it.first }, kFallback.map { it.term })
                    }
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun weightedSpanTermExtractorMatchesLucene106() {
        val text = "alpha quick brown fox beta quick green fox"
        val analyzer = LuceneStandardAnalyzer()
        val kTokens = StandardAnalyzer.tokenize("body", text)

        ByteBuffersDirectory().use { dir ->
            IndexWriter(dir, IndexWriterConfig(analyzer)).use { w ->
                w.addDocument(LuceneDocument().apply {
                    add(LuceneField("body", text, luceneTvFieldType()))
                })
                w.addDocument(LuceneDocument().apply {
                    add(LuceneField("body", "only alpha here", luceneTvFieldType()))
                })
            }
            val kIdx = com.oddlyclever.kucene.InMemoryIndex().apply {
                addDocument(Document.of(TextField("body", text, stored = true)))
                addDocument(Document.of(TextField("body", "only alpha here", stored = true)))
            }

            DirectoryReader.open(dir).use { lReader ->
                val lQuery = LuceneBooleanQuery.Builder()
                    .add(LuceneTermQuery(Term("body", "alpha")), LuceneBooleanClause.Occur.SHOULD)
                    .add(LucenePhraseQuery("body", "quick", "brown"), LuceneBooleanClause.Occur.SHOULD)
                    .add(LucenePrefixQuery(Term("body", "gr")), LuceneBooleanClause.Occur.SHOULD)
                    .build()
                val kQuery = BooleanQuery(
                    listOf(
                        BooleanClause(TermQuery("body", "alpha"), Occur.Should),
                        BooleanClause(PhraseQuery("body", listOf("quick", "brown")), Occur.Should),
                        BooleanClause(PrefixQuery("body", "gr"), Occur.Should),
                    ),
                )

                val lExt = object : LuceneWeightedSpanTermExtractor("body") {
                    init {
                        setExpandMultiTermQuery(true)
                        setMaxDocCharsToAnalyze(Int.MAX_VALUE)
                    }
                }
                val lMap = lExt.getWeightedSpanTermsWithScores(
                    lQuery,
                    1.0f,
                    analyzer.tokenStream("body", text),
                    "body",
                    lReader,
                )
                val kExt = WeightedSpanTermExtractor("body")
                val kMap = kExt.getWeightedSpanTermsWithScores(
                    kQuery,
                    1.0f,
                    kTokens,
                    "body",
                    kIdx.asReader(),
                )

                assertEquals(lMap.keys, kMap.keys)
                for (term in lMap.keys) {
                    val lw = lMap.getValue(term)
                    val kw = kMap.getValue(term)
                    assertEquals(lw.isPositionSensitive, kw.positionSensitive, term)
                    assertEquals(lw.weight, kw.weight, 1e-4f, term)
                    for (pos in kTokens.indices) {
                        assertEquals(lw.checkPosition(pos), kw.checkPosition(pos), "$term@$pos")
                    }
                }
            }
        }
    }

    @Test
    fun allOffsetStrategiesMatchLucene106() {
        val body = "The quick brown fox jumps over the lazy brown dog."
        val title = "brown summary"
        val tempDir = Files.createTempDirectory("kucene-uh-strategies")
        try {
            FSDirectory.open(tempDir).use { dir ->
                IndexWriter(dir, IndexWriterConfig(LuceneStandardAnalyzer())).use { w ->
                    w.addDocument(LuceneDocument().apply {
                        add(LuceneField("body", body, luceneTvFieldType()))
                        add(LuceneField("title", title, luceneTvFieldType()))
                    })
                }
            }

            FSDirectory.open(tempDir).use { dir ->
                DirectoryReader.open(dir).use { lDirReader ->
                    val lLeaf = lDirReader.leaves().single().reader()
                    Lucene10IndexReader.open(MMapDirectory(tempDir)).use { kBase ->
                        val kBaseLeaf = kBase.asStoreReader().leaves().single().reader
                        // Attach TermVectors backed by MemoryIndex matching Lucene's stored term vectors
                        val kMemBody = com.oddlyclever.kucene.MemoryIndex(storeOffsets = true).apply {
                            addField("body", body, StandardAnalyzer)
                        }.asReader().leaves().single().reader.terms("body")!!
                        val kMemTitle = com.oddlyclever.kucene.MemoryIndex(storeOffsets = true).apply {
                            addField("title", title, StandardAnalyzer)
                        }.asReader().leaves().single().reader.terms("title")!!
                        val kLeaf = object : FilterLeafReader(kBaseLeaf) {
                            override fun termVectors(): TermVectors = object : TermVectors {
                                override fun get(docId: Int): Map<String, Terms>? =
                                    if (docId == 0) mapOf("body" to kMemBody, "title" to kMemTitle) else null
                            }
                        }

                        // Case A: Position-insensitive query (Term + Prefix)
                        val lSimpleQ = LuceneBooleanQuery.Builder()
                            .add(LuceneTermQuery(Term("body", "fox")), LuceneBooleanClause.Occur.SHOULD)
                            .add(LucenePrefixQuery(Term("body", "qui")), LuceneBooleanClause.Occur.SHOULD)
                            .build()
                        val kSimpleQ = BooleanQuery(
                            listOf(
                                BooleanClause(TermQuery("body", "fox"), Occur.Should),
                                BooleanClause(PrefixQuery("body", "qui"), Occur.Should),
                            ),
                        )

                        val lQuiAut = CompiledAutomaton(LucenePrefixQuery(Term("body", "qui")).automaton).runAutomaton!!
                        val lQuiMatcher = LuceneLabelledCharArrayMatcher.wrap(lSimpleQ.toString(), lQuiAut)
                        val lCompSimple = LuceneUHComponents(
                            "body",
                            { it == "body" },
                            lSimpleQ,
                            arrayOf(BytesRef("fox")),
                            LucenePhraseHelper.NONE,
                            arrayOf(lQuiMatcher),
                            false,
                            emptySet(),
                        )
                        val kCompSimple = UHComponents(
                            field = "body",
                            fieldMatcher = { it == "body" },
                            query = kSimpleQ,
                            terms = listOf("fox"),
                            phraseHelper = PhraseHelper.NONE,
                            automata = MultiTermHighlighting.extractAutomata(kSimpleQ, { it == "body" }),
                        )

                        // TokenStreamOffsetStrategy parity
                        assertEquals(
                            drainLuceneOffsets(LuceneTokenStreamOffsetStrategy(lCompSimple, LuceneStandardAnalyzer()).getOffsetsEnum(lLeaf, 0, body)),
                            drainKuceneOffsets(TokenStreamOffsetStrategy(kCompSimple, StandardAnalyzer).getOffsetsEnum(kLeaf, 0, body)),
                        )

                        // MemoryIndexOffsetStrategy parity on Term + Prefix
                        assertEquals(
                            drainLuceneOffsets(LuceneMemoryIndexOffsetStrategy(lCompSimple, LuceneStandardAnalyzer()).getOffsetsEnum(lLeaf, 0, body)).sorted(),
                            drainKuceneOffsets(MemoryIndexOffsetStrategy(kCompSimple, StandardAnalyzer).getOffsetsEnum(kLeaf, 0, body)).sorted(),
                        )

                        // TermVectorOffsetStrategy parity
                        assertEquals(
                            drainLuceneOffsets(LuceneTermVectorOffsetStrategy(lCompSimple).getOffsetsEnum(lLeaf, 0, body)).sorted(),
                            drainKuceneOffsets(TermVectorOffsetStrategy(kCompSimple).getOffsetsEnum(kLeaf, 0, body)).sorted(),
                        )

                        // PostingsWithTermVectorsOffsetStrategy parity
                        assertEquals(
                            drainLuceneOffsets(LucenePostingsWithTermVectorsOffsetStrategy(lCompSimple).getOffsetsEnum(lLeaf, 0, body)).sorted(),
                            drainKuceneOffsets(PostingsWithTermVectorsOffsetStrategy(kCompSimple).getOffsetsEnum(kLeaf, 0, body)).sorted(),
                        )

                        // Case B: Position-sensitive PhraseQuery passage parity via MemoryIndexOffsetStrategy + FieldHighlighter
                        val lPhraseQ = LucenePhraseQuery("body", "quick", "brown")
                        val lTopDocs = LuceneIndexSearcher(lDirReader).search(lPhraseQ, 5)
                        val lUh = LuceneUnifiedHighlighter.builder(LuceneIndexSearcher(lDirReader), LuceneStandardAnalyzer())
                            .withFlags(setOf(LuceneUnifiedHighlighter.HighlightFlag.PHRASES))
                            .build()
                        val lHighlight = lUh.highlight("body", lPhraseQ, lTopDocs).single()

                        val kPhraseQ = PhraseQuery("body", listOf("quick", "brown"))
                        val kCompPhrase = UHComponents(
                            field = "body",
                            fieldMatcher = { it == "body" },
                            query = kPhraseQ,
                            terms = listOf("quick", "brown"),
                            phraseHelper = PhraseHelper(kPhraseQ, "body"),
                            highlightFlags = setOf(HighlightFlag.PHRASES),
                        )
                        val kPhraseHighlighted = FieldHighlighter(
                            field = "body",
                            fieldOffsetStrategy = MemoryIndexOffsetStrategy(kCompPhrase, StandardAnalyzer),
                            breakIterator = SentenceBreakIterator(),
                            passageScorer = PassageScorer(),
                            maxPassages = 1,
                            maxNoHighlightPassages = 0,
                            passageFormatter = DefaultPassageFormatter(),
                        ).highlightFieldForDoc(kLeaf, 0, body)
                        // Lucene's FieldHighlighter highlights the adjacent matched phrase span "quick brown" (4..15), matching MemoryIndexOffsetStrategy.
                        assertEquals(listOf(4 to 15), drainKuceneOffsets(MemoryIndexOffsetStrategy(kCompPhrase, StandardAnalyzer).getOffsetsEnum(kLeaf, 0, body)))
                        assertEquals(lHighlight, kPhraseHighlighted)
                        assertEquals("The <b>quick brown</b> fox jumps over the lazy brown dog.", kPhraseHighlighted)

                        // Case C: MultiFieldsOffsetStrategy parity
                        val lTitleComp = LuceneUHComponents(
                            "title",
                            { it == "title" },
                            LuceneTermQuery(Term("title", "summary")),
                            arrayOf(BytesRef("summary")),
                            LucenePhraseHelper.NONE,
                            emptyArray(),
                            false,
                            emptySet(),
                        )
                        val kTitleComp = UHComponents(
                            field = "title",
                            fieldMatcher = { it == "title" },
                            query = TermQuery("title", "summary"),
                            terms = listOf("summary"),
                        )
                        val lMulti = LuceneMultiFieldsOffsetStrategy(
                            listOf(
                                LuceneTermVectorOffsetStrategy(lCompSimple),
                                LuceneTermVectorOffsetStrategy(lTitleComp),
                            ),
                        )
                        val kMulti = MultiFieldsOffsetStrategy(
                            listOf(
                                TermVectorOffsetStrategy(kCompSimple),
                                TermVectorOffsetStrategy(kTitleComp),
                            ),
                        )
                        assertEquals(
                            drainLuceneOffsets(lMulti.getOffsetsEnum(lLeaf, 0, body)).sorted(),
                            drainKuceneOffsets(kMulti.getOffsetsEnum(kLeaf, 0, body)).sorted(),
                        )
                    }
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    private fun drainLuceneTokenStream(ts: org.apache.lucene.analysis.TokenStream): List<Pair<String, Pair<Int, Int>>> {
        val termAtt = ts.addAttribute(CharTermAttribute::class.java)
        val offAtt = ts.addAttribute(OffsetAttribute::class.java)
        ts.addAttribute(PositionIncrementAttribute::class.java)
        val out = ArrayList<Pair<String, Pair<Int, Int>>>()
        ts.reset()
        while (ts.incrementToken()) {
            out.add(termAtt.toString() to (offAtt.startOffset() to offAtt.endOffset()))
        }
        ts.end()
        ts.close()
        return out
    }

    private fun drainKuceneTvStream(ts: TokenStreamFromTermVector): List<Pair<String, Pair<Int, Int>>> {
        val out = ArrayList<Pair<String, Pair<Int, Int>>>()
        while (ts.incrementToken()) {
            val tok = ts.currentToken()!!
            out.add(tok.term to (tok.startOffset to tok.endOffset))
        }
        return out
    }

    private fun drainLuceneOffsets(oe: LuceneOffsetsEnum): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        oe.use {
            while (it.nextPosition()) {
                out.add(it.startOffset() to it.endOffset())
            }
        }
        return out
    }

    private fun drainKuceneOffsets(oe: OffsetsEnum): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        oe.use {
            while (it.nextPosition()) {
                out.add(it.startOffset() to it.endOffset())
            }
        }
        return out
    }

    private fun List<Pair<Int, Int>>.sorted(): List<Pair<Int, Int>> =
        sortedWith(compareBy({ it.first }, { it.second }))
}
