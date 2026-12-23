package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.highlighter.matchhighlight.MatchRegionRetriever
import com.oddlyclever.kucene.highlighter.matchhighlight.OffsetRange
import com.oddlyclever.kucene.highlighter.matchhighlight.OffsetsFromTokens
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.highlight.TokenSources as LuceneTokenSources
import org.apache.lucene.search.uhighlight.CustomSeparatorBreakIterator as LuceneCustomSeparatorBreakIterator
import org.apache.lucene.search.uhighlight.UnifiedHighlighter as LuceneUnifiedHighlighter
import org.apache.lucene.search.uhighlight.WholeBreakIterator as LuceneWholeBreakIterator
import org.apache.lucene.search.vectorhighlight.FastVectorHighlighter as LuceneFastVectorHighlighter
import org.apache.lucene.search.vectorhighlight.SimpleFragListBuilder as LuceneSimpleFragListBuilder
import org.apache.lucene.search.vectorhighlight.SimpleFragmentsBuilder as LuceneSimpleFragmentsBuilder
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class LuceneHighlighterMethodGapsParityTest {

    @Test
    fun tokenSourcesAndBreakIteratorsNextNMatchLucene106() {
        val kIdxTmp = InMemoryIndex(StandardAnalyzer).apply {
            addDocument(Document.of(TextField("body", "alpha beta gamma", stored = true)))
        }
        val kDoc = kIdxTmp.asReader().storedFields().document(0)
        val lDoc = LuceneDocument().apply {
            add(LuceneTextField("body", "alpha beta gamma", LuceneField.Store.YES))
        }
        val kTerms = TokenSources.getTokenStream(kDoc, "body", StandardAnalyzer).map { it.term }
        @Suppress("DEPRECATION")
        val lStream = LuceneTokenSources.getTokenStream(lDoc, "body", LuceneStandardAnalyzer())
        val lTerms = lStream.use { ts ->
            val attr = ts.addAttribute(org.apache.lucene.analysis.tokenattributes.CharTermAttribute::class.java)
            val out = mutableListOf<String>()
            ts.reset()
            while (ts.incrementToken()) out.add(attr.toString())
            ts.end()
            out
        }
        assertEquals(lTerms, kTerms)
        assertFailsWith<IllegalArgumentException> { TokenSources.getTokenStream(kDoc, "missing", StandardAnalyzer) }

        val kWhole = WholeBreakIterator().apply { setText("hello world") }
        val lWhole = LuceneWholeBreakIterator().apply { setText("hello world") }
        assertEquals(lWhole.next(0), kWhole.next(0))
        assertEquals(lWhole.next(1), kWhole.next(1))
        assertEquals(lWhole.next(1), kWhole.next(1))
        assertEquals(lWhole.next(-1), kWhole.next(-1))

        val kSep = CustomSeparatorBreakIterator('|').apply { setText("one|two|three") }
        val lSep = LuceneCustomSeparatorBreakIterator('|').apply { setText("one|two|three") }
        assertEquals(lSep.next(0), kSep.next(0))
        assertEquals(lSep.next(2), kSep.next(2))
        assertEquals(lSep.next(-1), kSep.next(-1))
        assertEquals(lSep.next(5), kSep.next(5))
    }

    @Test
    fun unifiedHighlighterDocIdsMatchRegionLeafAndFvh10ArgMatchLucene106() {
        val text = "Apache Lucene Kotlin search engine"
        val kIdx = InMemoryIndex(StandardAnalyzer).apply {
            addDocument(Document.of(TextField("body", text, stored = true)))
            addDocument(Document.of(TextField("body", "other doc", stored = true)))
        }
        val kReader = kIdx.asReader()
        val kSearcher = IndexSearcher(kReader)
        val kQuery = TermQuery("body", "kotlin")

        val lDir = ByteBuffersDirectory()
        val lAnalyzer = LuceneStandardAnalyzer()
        val tvType = org.apache.lucene.document.FieldType(LuceneTextField.TYPE_STORED).apply {
            setStoreTermVectors(true)
            setStoreTermVectorPositions(true)
            setStoreTermVectorOffsets(true)
            freeze()
        }
        IndexWriter(lDir, IndexWriterConfig(lAnalyzer)).use { w ->
            w.addDocument(LuceneDocument().apply { add(LuceneField("body", text, tvType)) })
            w.addDocument(LuceneDocument().apply { add(LuceneField("body", "other doc", tvType)) })
        }
        DirectoryReader.open(lDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)
            val lQuery = LuceneTermQuery(LuceneTerm("body", "kotlin"))

            // UnifiedHighlighter.highlightFields with raw docIds
            val kUh = UnifiedHighlighter(kSearcher, StandardAnalyzer)
            val lUh = LuceneUnifiedHighlighter.builder(lSearcher, lAnalyzer).build()
            val kRes = kUh.highlightFields(listOf("body"), kQuery, intArrayOf(0, 1), intArrayOf(1))
            val lRes = lUh.highlightFields(arrayOf("body"), lQuery, intArrayOf(0, 1), intArrayOf(1))
            assertEquals(lRes["body"]!!.toList(), kRes["body"])

            // MatchRegionRetriever.highlightDocument(LeafReaderContext, contextDocId, ...)
            val kRetriever = MatchRegionRetriever(
                searcher = kSearcher,
                query = kQuery,
                fieldOffsetStrategySupplier = { f -> OffsetsFromTokens(f, StandardAnalyzer, kQuery) },
            )
            val kHighlights = LinkedHashMap<String, List<OffsetRange>>()
            val kLeaf = kReader.leaves().first()
            val kProvider = object : MatchRegionRetriever.FieldValueProvider {
                override fun getValues(field: String): List<String> = if (field == "body") listOf(text) else emptyList()
                override fun iterator(): Iterator<String> = listOf(text).iterator()
            }
            kRetriever.highlightDocument(kLeaf, 0, kProvider, { 10 }, kHighlights)
            assertEquals(listOf(OffsetRange(14, 20)), kHighlights["body"])

            // FastVectorHighlighter 10-arg getBestFragment
            val kFvh = FastVectorHighlighter(analyzer = StandardAnalyzer)
            val lFvh = LuceneFastVectorHighlighter()
            val kFq = kFvh.getFieldQuery(kQuery)
            val lFq = lFvh.getFieldQuery(lQuery, lReader)
            val kFrag = kFvh.getBestFragment(
                kFq,
                kReader,
                0,
                "body",
                100,
                SimpleFragListBuilder(),
                SimpleFragmentsBuilder(),
                arrayOf("["),
                arrayOf("]"),
                DefaultEncoder(),
            )
            val lFrag = lFvh.getBestFragment(
                lFq,
                lReader,
                0,
                "body",
                100,
                LuceneSimpleFragListBuilder(),
                LuceneSimpleFragmentsBuilder(),
                arrayOf("["),
                arrayOf("]"),
                org.apache.lucene.search.highlight.DefaultEncoder(),
            )
            assertNotNull(kFrag)
            assertEquals(lFrag, kFrag)
        }
        lDir.close()
    }
}
