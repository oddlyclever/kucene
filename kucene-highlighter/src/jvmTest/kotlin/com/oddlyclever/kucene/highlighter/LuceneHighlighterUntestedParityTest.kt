package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MemoryIndex
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.highlighter.matchhighlight.MatchRegionRetriever
import com.oddlyclever.kucene.highlighter.matchhighlight.OffsetRange
import com.oddlyclever.kucene.highlighter.matchhighlight.OffsetsFromTokens
import com.oddlyclever.kucene.highlighter.matchhighlight.OffsetsFromValues
import java.text.BreakIterator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import org.apache.lucene.analysis.TokenStream as LuceneTokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute as LuceneCharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute as LuceneOffsetAttribute
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.FieldType as LuceneFieldType
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader as LuceneDirectoryReader
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import org.apache.lucene.index.IndexWriter as LuceneIndexWriter
import org.apache.lucene.index.IndexWriterConfig as LuceneIndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.highlight.Highlighter as LuceneHighlighter
import org.apache.lucene.search.highlight.InvalidTokenOffsetsException as LuceneInvalidTokenOffsetsException
import org.apache.lucene.search.highlight.QueryTermScorer as LuceneQueryTermScorer
import org.apache.lucene.search.highlight.SimpleHTMLFormatter as LuceneSimpleHTMLFormatter
import org.apache.lucene.search.matchhighlight.MatchRegionRetriever as LuceneMatchRegionRetriever
import org.apache.lucene.search.matchhighlight.OffsetsFromTokens as LuceneOffsetsFromTokens
import org.apache.lucene.search.matchhighlight.OffsetsFromValues as LuceneOffsetsFromValues
import org.apache.lucene.search.vectorhighlight.BreakIteratorBoundaryScanner as LuceneBreakIteratorBoundaryScanner
import org.apache.lucene.store.ByteBuffersDirectory

class LuceneHighlighterUntestedParityTest {
    @Test
    fun invalidTokenOffsetsExceptionMatchesLucene106() {
        val text = "abc"
        assertFailsWith<InvalidTokenOffsetsException> {
            ClassicHighlighter(QueryTermScorer(TermQuery("body", "abc"))).getBestFragment(
                listOf(Token("abc", 0, 0, 10)),
                text,
            )
        }

        val badStream = object : LuceneTokenStream() {
            private val termAtt = addAttribute(LuceneCharTermAttribute::class.java)
            private val offAtt = addAttribute(LuceneOffsetAttribute::class.java)
            private var done = false

            override fun reset() {
                done = false
            }

            override fun incrementToken(): Boolean {
                if (done) return false
                done = true
                clearAttributes()
                termAtt.append("abc")
                offAtt.setOffset(0, 10)
                return true
            }
        }
        assertFailsWith<LuceneInvalidTokenOffsetsException> {
            LuceneHighlighter(
                LuceneSimpleHTMLFormatter(),
                LuceneQueryTermScorer(LuceneTermQuery(LuceneTerm("body", "abc"))),
            ).getBestFragment(badStream, text)
        }
    }

    @Test
    fun offsetsStrategiesMatchLucene106() {
        val text = "Apache Lucene Kotlin Multiplatform search engine"
        val lAnalyzer = LuceneStandardAnalyzer()
        val lDir = ByteBuffersDirectory()
        val offsetType = LuceneFieldType(LuceneTextField.TYPE_STORED).apply {
            setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
            freeze()
        }
        LuceneIndexWriter(lDir, LuceneIndexWriterConfig(lAnalyzer)).use { lw ->
            lw.addDocument(LuceneDocument().apply { add(LuceneField("body", text, offsetType)) })
        }

        val kMem = MemoryIndex(storeOffsets = true).apply { addField("body", text, StandardAnalyzer) }
        val kMemSearcher = kMem.createSearcher()
        val kQuery = TermQuery("body", "kotlin")
        val lQuery = LuceneTermQuery(LuceneTerm("body", "kotlin"))

        val kMemHits = ArrayList<Map<String, List<OffsetRange>>>()
        MatchRegionRetriever(kMemSearcher, kQuery, StandardAnalyzer)
            .highlightDocuments(kMemSearcher.search(kQuery, 10)) { _, _, _, _, hits -> kMemHits.add(hits) }

        val kIdx = InMemoryIndex(StandardAnalyzer).apply {
            addDocument(Document(listOf(TextField("body", text, stored = true))))
        }
        val kSearcher = IndexSearcher(kIdx.asReader())

        val kTokHits = ArrayList<Map<String, List<OffsetRange>>>()
        MatchRegionRetriever(kSearcher, kQuery, fieldOffsetStrategySupplier = { f -> OffsetsFromTokens(f, StandardAnalyzer, kQuery) })
            .highlightDocuments(kSearcher.search(kQuery, 10)) { _, _, _, _, hits -> kTokHits.add(hits) }

        val kValHits = ArrayList<Map<String, List<OffsetRange>>>()
        MatchRegionRetriever(kSearcher, kQuery, fieldOffsetStrategySupplier = { f -> OffsetsFromValues(f) })
            .highlightDocuments(kSearcher.search(kQuery, 10)) { _, _, _, _, hits -> kValHits.add(hits) }

        LuceneDirectoryReader.open(lDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)
            val lTop = lSearcher.search(lQuery, 10)
            val lOffsetHits = ArrayList<List<OffsetRange>>()
            LuceneMatchRegionRetriever(lSearcher, lQuery, lAnalyzer, { true }, { true })
                .highlightDocuments(lTop) { _, _, _, _, hits ->
                    lOffsetHits.add(hits["body"].orEmpty().map { OffsetRange(it.from, it.to) })
                }

            val lTokHits = ArrayList<List<OffsetRange>>()
            LuceneMatchRegionRetriever(
                lSearcher,
                lQuery,
                { f -> LuceneOffsetsFromTokens(f, lAnalyzer) },
                { true },
                { true },
            ).highlightDocuments(lTop) { _, _, _, _, hits ->
                lTokHits.add(hits["body"].orEmpty().map { OffsetRange(it.from, it.to) })
            }

            val lValHits = ArrayList<List<OffsetRange>>()
            LuceneMatchRegionRetriever(
                lSearcher,
                lQuery,
                { f -> LuceneOffsetsFromValues(f, lAnalyzer) },
                { true },
                { true },
            ).highlightDocuments(lTop) { _, _, _, _, hits ->
                lValHits.add(hits["body"].orEmpty().map { OffsetRange(it.from, it.to) })
            }

            assertEquals(lOffsetHits, kMemHits.map { it["body"].orEmpty() })
            assertEquals(lTokHits, kTokHits.map { it["body"].orEmpty() })
            assertEquals(lValHits, kValHits.map { it["body"].orEmpty() })
        }
    }

    @Test
    fun breakIteratorBoundaryScannerMatchesLucene106() {
        val sample = StringBuilder("Alpha beta gamma delta epsilon zeta")
        val kScanner = BreakIteratorBoundaryScanner(WordBreakIterator())
        val lScanner = LuceneBreakIteratorBoundaryScanner(BreakIterator.getWordInstance(java.util.Locale.ROOT))

        for (pos in listOf(0, 1, 7, 13, 20)) {
            val kStart = kScanner.findStartOffset(sample, pos)
            val lStart = lScanner.findStartOffset(sample, pos)
            val kEnd = kScanner.findEndOffset(sample, pos)
            val lEnd = lScanner.findEndOffset(sample, pos)
            assertEquals(lStart, kStart, "findStartOffset mismatch at pos=$pos")
            assertEquals(lEnd, kEnd, "findEndOffset mismatch at pos=$pos")
        }
        // At end-of-buffer, Lucene adds BreakIterator.DONE (-1) to start; Kucene guards DONE and returns start.
        assertEquals(sample.length, kScanner.findEndOffset(sample, sample.length))
        assertEquals(lScanner.findStartOffset(sample, sample.length), kScanner.findStartOffset(sample, sample.length))
        assertNotNull(kScanner)
    }
}
