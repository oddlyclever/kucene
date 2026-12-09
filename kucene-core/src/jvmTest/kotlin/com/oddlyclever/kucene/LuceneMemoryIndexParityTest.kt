package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.PostingsEnum
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.index.PostingsEnum as LucenePostingsEnum
import org.apache.lucene.index.Term
import org.apache.lucene.index.memory.MemoryIndex as LuceneMemoryIndex
import org.apache.lucene.queries.spans.SpanNearQuery as LuceneSpanNearQuery
import org.apache.lucene.queries.spans.SpanNotQuery as LuceneSpanNotQuery
import org.apache.lucene.queries.spans.SpanOrQuery as LuceneSpanOrQuery
import org.apache.lucene.queries.spans.SpanQuery as LuceneSpanQuery
import org.apache.lucene.queries.spans.SpanTermQuery as LuceneSpanTermQuery
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.ConstantScoreQuery as LuceneConstantScoreQuery
import org.apache.lucene.search.DisjunctionMaxQuery as LuceneDisjunctionMaxQuery
import org.apache.lucene.search.MultiPhraseQuery as LuceneMultiPhraseQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.WildcardQuery as LuceneWildcardQuery
import org.apache.lucene.search.similarities.BM25Similarity as LuceneBM25Similarity
import org.apache.lucene.search.similarities.BooleanSimilarity as LuceneBooleanSimilarity
import org.apache.lucene.search.similarities.ClassicSimilarity as LuceneClassicSimilarity
import org.apache.lucene.search.similarities.Similarity as LuceneSimilarity
import org.apache.lucene.util.BytesRef
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LuceneMemoryIndexParityTest {
    @Test
    fun scoresMatchLucene106AcrossTermPhraseBooleanSpanAndSimilarities() {
        val similarities: List<Pair<Similarity, LuceneSimilarity>> = listOf(
            BM25Similarity() to LuceneBM25Similarity(),
            BM25Similarity(1.5f, 0.5f) to LuceneBM25Similarity(1.5f, 0.5f),
            ClassicSimilarity() to LuceneClassicSimilarity(),
            BooleanSimilarity() to LuceneBooleanSimilarity(),
        )

        LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { luceneAnalyzer ->
            for ((kSim, lSim) in similarities) {
                val kMem = MemoryIndex()
                val lMem = LuceneMemoryIndex()
                kMem.setSimilarity(kSim)
                lMem.setSimilarity(lSim)

                kMem.addField("title", "Apache Lucene and Kotlin search", StandardAnalyzer)
                lMem.addField("title", "Apache Lucene and Kotlin search", luceneAnalyzer)

                kMem.addField(
                    "body",
                    "The quick brown fox jumps over the lazy dog and brown fox again",
                    StandardAnalyzer,
                )
                lMem.addField(
                    "body",
                    "The quick brown fox jumps over the lazy dog and brown fox again",
                    luceneAnalyzer,
                )

                val cases: List<Pair<Query, LuceneQuery>> = listOf(
                    TermQuery("body", "brown") to LuceneTermQuery(Term("body", "brown")),
                    TermQuery("body", "quick") to LuceneTermQuery(Term("body", "quick")),
                    TermQuery("body", "missing") to LuceneTermQuery(Term("body", "missing")),
                    BoostQuery(TermQuery("title", "kotlin"), 2.5f) to
                        LuceneBoostQuery(LuceneTermQuery(Term("title", "kotlin")), 2.5f),
                    BoostQuery(ConstantScoreQuery(TermQuery("body", "dog")), 3.0f) to
                        LuceneBoostQuery(LuceneConstantScoreQuery(LuceneTermQuery(Term("body", "dog"))), 3.0f),
                    PhraseQuery("body", listOf("quick", "brown", "fox")) to
                        LucenePhraseQuery("body", "quick", "brown", "fox"),
                    PhraseQuery("body", listOf("fox", "dog"), slop = 4) to
                        LucenePhraseQuery(4, "body", "fox", "dog"),
                    PhraseQuery("body", listOf("fox", "dog"), slop = 1) to
                        LucenePhraseQuery(1, "body", "fox", "dog"),
                    MultiPhraseQuery(
                        "body",
                        listOf(listOf("quick", "lazy"), listOf("brown", "dog")),
                    ) to LuceneMultiPhraseQuery.Builder()
                        .add(arrayOf(Term("body", "quick"), Term("body", "lazy")))
                        .add(arrayOf(Term("body", "brown"), Term("body", "dog")))
                        .build(),
                    BooleanQuery(
                        listOf(
                            BooleanClause(TermQuery("title", "lucene"), Occur.Must),
                            BooleanClause(TermQuery("body", "brown"), Occur.Should),
                            BooleanClause(TermQuery("body", "cat"), Occur.MustNot),
                        ),
                    ) to LuceneBooleanQuery.Builder()
                        .add(LuceneTermQuery(Term("title", "lucene")), LuceneBooleanClause.Occur.MUST)
                        .add(LuceneTermQuery(Term("body", "brown")), LuceneBooleanClause.Occur.SHOULD)
                        .add(LuceneTermQuery(Term("body", "cat")), LuceneBooleanClause.Occur.MUST_NOT)
                        .build(),
                    DisjunctionMaxQuery(
                        listOf(TermQuery("title", "search"), TermQuery("body", "fox")),
                        tieBreakerMultiplier = 0.25f,
                    ) to LuceneDisjunctionMaxQuery(
                        listOf(LuceneTermQuery(Term("title", "search")), LuceneTermQuery(Term("body", "fox"))),
                        0.25f,
                    ),
                    PrefixQuery("body", "jum") to LucenePrefixQuery(Term("body", "jum")),
                    WildcardQuery("body", "br*n") to LuceneWildcardQuery(Term("body", "br*n")),
                    SpanTermQuery("body", "brown") to LuceneSpanTermQuery(Term("body", "brown")),
                    SpanNearQuery(
                        listOf(SpanTermQuery("body", "brown"), SpanTermQuery("body", "jumps")),
                        slop = 2,
                        inOrder = true,
                    ) to LuceneSpanNearQuery(
                        arrayOf<LuceneSpanQuery>(
                            LuceneSpanTermQuery(Term("body", "brown")),
                            LuceneSpanTermQuery(Term("body", "jumps")),
                        ),
                        2,
                        true,
                    ),
                    SpanNearQuery(
                        listOf(SpanTermQuery("body", "dog"), SpanTermQuery("body", "fox")),
                        slop = 4,
                        inOrder = false,
                    ) to LuceneSpanNearQuery(
                        arrayOf<LuceneSpanQuery>(
                            LuceneSpanTermQuery(Term("body", "dog")),
                            LuceneSpanTermQuery(Term("body", "fox")),
                        ),
                        4,
                        false,
                    ),
                    SpanOrQuery(
                        listOf(SpanTermQuery("body", "quick"), SpanTermQuery("body", "lazy")),
                    ) to LuceneSpanOrQuery(
                        LuceneSpanTermQuery(Term("body", "quick")),
                        LuceneSpanTermQuery(Term("body", "lazy")),
                    ),
                    SpanNotQuery(
                        SpanNearQuery(
                            listOf(SpanTermQuery("body", "brown"), SpanTermQuery("body", "fox")),
                            slop = 0,
                            inOrder = true,
                        ),
                        SpanTermQuery("body", "quick"),
                        pre = 1,
                        post = 0,
                    ) to LuceneSpanNotQuery(
                        LuceneSpanNearQuery(
                            arrayOf<LuceneSpanQuery>(
                                LuceneSpanTermQuery(Term("body", "brown")),
                                LuceneSpanTermQuery(Term("body", "fox")),
                            ),
                            0,
                            true,
                        ),
                        LuceneSpanTermQuery(Term("body", "quick")),
                        1,
                        0,
                    ),
                )

                for ((kq, lq) in cases) {
                    val expected = lMem.search(lq)
                    val actual = kMem.search(kq)
                    assertTrue(
                        abs(expected - actual) <= 1e-5f,
                        "Score mismatch for $kq under ${kSim::class.simpleName}: expected=$expected, actual=$actual",
                    )
                }

                kMem.freeze()
                lMem.freeze()
                for ((kq, lq) in cases) {
                    val expected = lMem.search(lq)
                    val actual = kMem.search(kq)
                    assertTrue(
                        abs(expected - actual) <= 1e-5f,
                        "Frozen score mismatch for $kq: expected=$expected, actual=$actual",
                    )
                }

                // Verify reset() allows clean reuse on a new document
                kMem.reset()
                lMem.reset()
                kMem.addField("body", "new document text", StandardAnalyzer)
                lMem.addField("body", "new document text", luceneAnalyzer)
                assertTrue(
                    abs(
                        lMem.search(LuceneTermQuery(Term("body", "document"))) -
                            kMem.search(TermQuery("body", "document")),
                    ) <= 1e-5f,
                )
                assertEquals(0.0f, kMem.search(TermQuery("body", "brown")))
            }
        }
    }

    @Test
    fun multiValueOffsetsAndPositionsMatchLucene106() {
        val kMem = MemoryIndex(storeOffsets = true)
        val lMem = LuceneMemoryIndex(true)

        val chunks = listOf("alpha beta", "gamma beta delta")
        LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { luceneAnalyzer ->
            for (chunk in chunks) {
                kMem.addField("body", chunk, StandardAnalyzer, positionIncrementGap = 100, offsetGap = 1)
                lMem.addField("body", luceneAnalyzer.tokenStream("body", chunk), 100, 1)
            }
        }

        // Cross-value phrase with gap=100
        val tightPhraseK = PhraseQuery("body", listOf("beta", "gamma"), slop = 50)
        val tightPhraseL = LucenePhraseQuery(50, "body", "beta", "gamma")
        assertEquals(lMem.search(tightPhraseL), kMem.search(tightPhraseK))

        val spanGapK = PhraseQuery("body", listOf("beta", "gamma"), slop = 100)
        val spanGapL = LucenePhraseQuery(100, "body", "beta", "gamma")
        assertTrue(abs(lMem.search(spanGapL) - kMem.search(spanGapK)) <= 1e-5f)

        val lReader = lMem.createSearcher().indexReader.leaves().single().reader()
        val lTerms = assertNotNull(lReader.terms("body"))
        val lTe = lTerms.iterator()
        assertTrue(lTe.seekExact(BytesRef("beta")))
        val lPe = assertNotNull(lTe.postings(null, LucenePostingsEnum.OFFSETS.toInt()))
        assertEquals(0, lPe.nextDoc())

        kMem.asReader().use { kReader ->
            val kLeaf = kReader.leaves().single().reader
            val kTerms = assertNotNull(kLeaf.terms("body"))
            val kTe = kTerms.iterator()
            assertTrue(kTe.seekExact("beta"))
            val kPe = kTe.postings(PostingsEnum.OFFSETS)
            assertEquals(0, kPe.nextDoc())

            assertEquals(lPe.freq(), kPe.freq())
            repeat(lPe.freq()) {
                assertEquals(lPe.nextPosition(), kPe.nextPosition())
                assertEquals(lPe.startOffset(), kPe.startOffset())
                assertEquals(lPe.endOffset(), kPe.endOffset())
            }
        }
    }
}
