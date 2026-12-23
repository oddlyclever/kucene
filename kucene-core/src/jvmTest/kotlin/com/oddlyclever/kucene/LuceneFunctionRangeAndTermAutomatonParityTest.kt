package com.oddlyclever.kucene

import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.DoubleDocValuesField as LuceneDoubleDocValuesField
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.queries.function.FunctionRangeQuery as LuceneFunctionRangeQuery
import org.apache.lucene.queries.function.valuesource.DoubleFieldSource
import org.apache.lucene.queries.function.valuesource.LongFieldSource
import org.apache.lucene.sandbox.search.LargeNumHitsTopDocsCollector as LuceneLargeCollector
import org.apache.lucene.sandbox.search.LargeNumHitsTopDocsCollectorManager
import org.apache.lucene.sandbox.search.TermAutomatonQuery as LuceneTermAutomatonQuery
import org.apache.lucene.sandbox.search.TokenStreamToTermAutomatonQuery as LuceneTokenStreamToTermAutomatonQuery
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.ScoreDoc as LuceneScoreDoc
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.TopDocs as LuceneTopDocs
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneFunctionRangeAndTermAutomatonParityTest {

    private fun assertTopDocsParity(expected: LuceneTopDocs, actual: TopDocs, label: String) {
        assertEquals(expected.totalHits.value().toInt(), actual.totalHits, "$label totalHits")
        assertEquals(expected.scoreDocs.size, actual.scoreDocs.size, "$label hit count")
        for (i in actual.scoreDocs.indices) {
            val e = expected.scoreDocs[i]
            val a = actual.scoreDocs[i]
            assertEquals(e.doc, a.docId, "$label doc[$i]")
            assertEquals(e.score.toDouble(), a.score.toDouble(), 1e-5, "$label score[$i]")
        }
    }

    @Test
    fun functionRangeQueryMatchesLucene() {
        val docs = listOf(
            Triple("d0", 10L, 1.25),
            Triple("d1", 25L, 2.5),
            Triple("d2", 50L, 4.75),
            Triple("d3", 75L, Double.NaN),
            Triple("d4", null, null),
        )
        val kIndex = InMemoryIndex(StandardAnalyzer)
        for ((id, lVal, dVal) in docs) {
            val fields = ArrayList<Field>()
            fields.add(StringField("id", id))
            if (lVal != null) fields.add(NumericDocValuesField("lv", lVal))
            if (dVal != null) fields.add(DoubleDocValuesField("dv", dVal))
            kIndex.addDocument(Document(fields))
        }
        val kSearcher = IndexSearcher(kIndex.asReader())

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                    for ((id, lVal, dVal) in docs) {
                        val doc = LuceneDocument().apply {
                            add(LuceneStringField("id", id, LuceneField.Store.YES))
                            if (lVal != null) add(LuceneNumericDocValuesField("lv", lVal))
                            if (dVal != null) add(LuceneDoubleDocValuesField("dv", dVal))
                        }
                        writer.addDocument(doc)
                    }
                    writer.commit()
                }
                DirectoryReader.open(dir).use { lr ->
                    val ls = LuceneIndexSearcher(lr)
                    val cases: List<Triple<String, Query, LuceneQuery>> = listOf(
                        Triple(
                            "double [1.25..4.75]",
                            FunctionRangeQuery(DoubleValuesSource.fromDoubleField("dv"), 1.25, 4.75, includeLower = true, includeUpper = true),
                            LuceneFunctionRangeQuery(DoubleFieldSource("dv"), "1.25", "4.75", true, true),
                        ),
                        Triple(
                            "double {1.25..4.75}",
                            FunctionRangeQuery(DoubleValuesSource.fromDoubleField("dv"), 1.25, 4.75, includeLower = false, includeUpper = false),
                            LuceneFunctionRangeQuery(DoubleFieldSource("dv"), "1.25", "4.75", false, false),
                        ),
                        Triple(
                            "double [2.5..*]",
                            FunctionRangeQuery(DoubleValuesSource.fromDoubleField("dv"), 2.5, null, includeLower = true, includeUpper = true),
                            LuceneFunctionRangeQuery(DoubleFieldSource("dv"), "2.5", null, true, true),
                        ),
                        Triple(
                            "long (10..75]",
                            FunctionRangeQuery(DoubleValuesSource.fromLongField("lv"), 10.0, 75.0, includeLower = false, includeUpper = true),
                            LuceneFunctionRangeQuery(LongFieldSource("lv"), "10", "75", false, true),
                        ),
                        Triple(
                            "long [*..25]",
                            FunctionRangeQuery(DoubleValuesSource.fromLongField("lv"), null, 25.0, includeLower = true, includeUpper = true),
                            LuceneFunctionRangeQuery(LongFieldSource("lv"), null, "25", true, true),
                        ),
                    )
                    for ((label, kq, lq) in cases) {
                        assertTopDocsParity(ls.search(lq, 10), kSearcher.search(kq, 10), label)
                    }
                }
            }
        }
    }

    @Test
    fun largeNumHitsCollectorMatchesLucene() {
        val kIndex = InMemoryIndex(StandardAnalyzer)
        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                    for (i in 0 until 60) {
                        val body = when {
                            i % 5 == 0 -> "five match match"
                            i % 2 == 0 -> "five match"
                            else -> "other"
                        }
                        kIndex.addDocument(Document.of(StringField("id", "$i"), TextField("body", body)))
                        writer.addDocument(
                            LuceneDocument().apply {
                                add(LuceneStringField("id", "$i", LuceneField.Store.YES))
                                add(LuceneTextField("body", body, LuceneField.Store.NO))
                            },
                        )
                    }
                    writer.commit()
                }
                val ks = IndexSearcher(kIndex.asReader())
                val kq = BooleanQuery(
                    listOf(
                        BooleanClause(TermQuery("body", "five"), Occur.Should),
                        BooleanClause(MatchAllDocsQuery, Occur.Should),
                    ),
                )
                DirectoryReader.open(dir).use { lr ->
                    val ls = LuceneIndexSearcher(lr)
                    val lq = LuceneBooleanQuery.Builder()
                        .add(LuceneTermQuery(LuceneTerm("body", "five")), LuceneBooleanClause.Occur.SHOULD)
                        .add(LuceneMatchAllDocsQuery.INSTANCE, LuceneBooleanClause.Occur.SHOULD)
                        .build()

                    for (hitLimit in listOf(1, 10, 25, 100)) {
                        val kc = LargeNumHitsTopDocsCollector(hitLimit)
                        val kTop = kc.collectAll(ks, kq)
                        val lTop = ls.search(lq, LargeNumHitsTopDocsCollectorManager(hitLimit))
                        assertTopDocsParity(lTop, kTop, "LargeNumHits($hitLimit)")
                    }

                    // Single-segment tie-breaking + topDocs(0) parity
                    val singleLeaf = lr.leaves()[0]
                    val directLucene = LuceneLargeCollector(4)
                    val leafCollector = directLucene.getLeafCollector(singleLeaf)
                    val kCollector = LargeNumHitsTopDocsCollector(4)
                    val pairs = listOf(0 to 2.0f, 1 to 1.0f, 2 to 2.0f, 3 to 2.0f, 4 to 5.0f)
                    for ((doc, sc) in pairs) {
                        leafCollector.setScorer(
                            object : org.apache.lucene.search.Scorable() {
                                override fun score(): Float = sc
                            },
                        )
                        leafCollector.collect(doc)
                        kCollector.collect(doc, sc.toDouble())
                    }
                    assertEquals(0, directLucene.topDocs(0).totalHits.value().toInt())
                    assertEquals(0, kCollector.topDocs(0).totalHits)
                    assertTopDocsParity(directLucene.topDocs(), kCollector.topDocs(), "DirectCollect")
                }
            }
        }
    }

    @Test
    fun termAutomatonAndTokenStreamParityAgainstLucene() {
        val docs = listOf(
            "here comes the sun",
            "here comes sun",
            "here comes the sun and comes bright sun",
            "here comes the other sun",
            "new york city skyline",
            "nyc city hall",
            "alpha beta alpha gamma delta",
        )
        val kIndex = InMemoryIndex(StandardAnalyzer)
        for ((i, text) in docs.withIndex()) {
            kIndex.addDocument(Document.of(StringField("id", "$i"), TextField("body", text)))
        }
        val ks = IndexSearcher(kIndex.asReader())

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                    for ((i, text) in docs.withIndex()) {
                        writer.addDocument(
                            LuceneDocument().apply {
                                add(LuceneStringField("id", "$i", LuceneField.Store.YES))
                                add(LuceneTextField("body", text, LuceneField.Store.NO))
                            },
                        )
                    }
                    writer.commit()
                }
                DirectoryReader.open(dir).use { lr ->
                    val ls = LuceneIndexSearcher(lr)

                    // 1. Linear with ANY ("comes * sun")
                    val kLinearAny = TermAutomatonQuery("body").apply {
                        val s0 = createState()
                        val s1 = createState()
                        val s2 = createState()
                        val s3 = createState()
                        setAccept(s3, true)
                        addTransition(s0, s1, "comes")
                        addAnyTransition(s1, s2)
                        addTransition(s2, s3, "sun")
                        finish()
                    }
                    val lLinearAny = LuceneTermAutomatonQuery("body").apply {
                        val s0 = createState()
                        val s1 = createState()
                        val s2 = createState()
                        val s3 = createState()
                        setAccept(s3, true)
                        addTransition(s0, s1, "comes")
                        addAnyTransition(s1, s2)
                        addTransition(s2, s3, "sun")
                        finish()
                    }
                    assertTopDocsParity(ls.search(lLinearAny, 10), ks.search(kLinearAny, 10), "linearAny")

                    // 2. Branching ("comes sun" | "comes * sun")
                    val kSlop = TermAutomatonQuery("body").apply {
                        val s0 = createState()
                        val s1 = createState()
                        val s2 = createState()
                        val s3 = createState()
                        setAccept(s3, true)
                        addTransition(s0, s1, "comes")
                        addAnyTransition(s1, s2)
                        addTransition(s1, s3, "sun")
                        addTransition(s2, s3, "sun")
                        finish()
                    }
                    val lSlop = LuceneTermAutomatonQuery("body").apply {
                        val s0 = createState()
                        val s1 = createState()
                        val s2 = createState()
                        val s3 = createState()
                        setAccept(s3, true)
                        addTransition(s0, s1, "comes")
                        addAnyTransition(s1, s2)
                        addTransition(s1, s3, "sun")
                        addTransition(s2, s3, "sun")
                        finish()
                    }
                    assertTopDocsParity(ls.search(lSlop, 10), ks.search(kSlop, 10), "branchingSlop")

                    // 3. Looping automaton ("alpha (beta|gamma|delta)* delta")
                    val kLoop = TermAutomatonQuery("body").apply {
                        val s0 = createState()
                        val s1 = createState()
                        val s2 = createState()
                        setAccept(s2, true)
                        addTransition(s0, s1, "alpha")
                        addTransition(s1, s1, "beta")
                        addTransition(s1, s1, "alpha")
                        addTransition(s1, s1, "gamma")
                        addTransition(s1, s2, "delta")
                        finish()
                    }
                    val lLoop = LuceneTermAutomatonQuery("body").apply {
                        val s0 = createState()
                        val s1 = createState()
                        val s2 = createState()
                        setAccept(s2, true)
                        addTransition(s0, s1, "alpha")
                        addTransition(s1, s1, "beta")
                        addTransition(s1, s1, "alpha")
                        addTransition(s1, s1, "gamma")
                        addTransition(s1, s2, "delta")
                        finish()
                    }
                    assertTopDocsParity(ls.search(lLoop, 10), ks.search(kLoop, 10), "looping")

                    // 4. TokenStreamToTermAutomatonQuery with synonym graph ("new york" | "nyc") + "city"
                    val graphTokens = listOf(
                        Token("new", position = 0, startOffset = 0, endOffset = 3, positionLength = 1),
                        Token("nyc", position = 0, startOffset = 0, endOffset = 8, positionLength = 2),
                        Token("york", position = 1, startOffset = 4, endOffset = 8, positionLength = 1),
                        Token("city", position = 2, startOffset = 9, endOffset = 13, positionLength = 1),
                    )
                    val kGraph = TokenStreamToTermAutomatonQuery().toQuery("body", graphTokens)
                    val lGraph = LuceneTokenStreamToTermAutomatonQuery().toQuery("body", toLuceneTokenStream(graphTokens))
                    assertTopDocsParity(ls.search(lGraph, 10), ks.search(kGraph, 10), "tokenStreamGraph")

                    // 5. TokenStreamToTermAutomatonQuery with '*' wildcard
                    val wildTokens = listOf(
                        Token("comes", position = 0, startOffset = 0, endOffset = 5),
                        Token("*", position = 1, startOffset = 6, endOffset = 7),
                        Token("sun", position = 2, startOffset = 8, endOffset = 11),
                    )
                    val kWild = TokenStreamToTermAutomatonQuery().toQuery("body", wildTokens)
                    val lWild = LuceneTokenStreamToTermAutomatonQuery().toQuery("body", toLuceneTokenStream(wildTokens))
                    assertTopDocsParity(ls.search(lWild, 10), ks.search(kWild, 10), "tokenStreamWild")
                }
            }
        }
    }

    private fun toLuceneTokenStream(tokens: List<Token>): TokenStream {
        return object : TokenStream() {
            private val termAttr = addAttribute(CharTermAttribute::class.java)
            private val posIncAttr = addAttribute(PositionIncrementAttribute::class.java)
            private val posLenAttr = addAttribute(PositionLengthAttribute::class.java)
            private val offsetAttr = addAttribute(OffsetAttribute::class.java)
            private var index = 0
            private var prevPos = -1

            override fun reset() {
                super.reset()
                index = 0
                prevPos = -1
            }

            override fun incrementToken(): Boolean {
                if (index >= tokens.size) return false
                clearAttributes()
                val t = tokens[index++]
                termAttr.setEmpty()!!.append(t.term)
                posIncAttr.positionIncrement = t.position - prevPos
                prevPos = t.position
                posLenAttr.positionLength = t.positionLength
                offsetAttr.setOffset(t.startOffset, t.endOffset)
                return true
            }
        }
    }
}
