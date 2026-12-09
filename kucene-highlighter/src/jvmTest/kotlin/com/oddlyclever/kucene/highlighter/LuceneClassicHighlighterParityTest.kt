package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.WildcardQuery
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.FuzzyQuery as LuceneFuzzyQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.WildcardQuery as LuceneWildcardQuery
import org.apache.lucene.search.highlight.DefaultEncoder as LuceneDefaultEncoder
import org.apache.lucene.search.highlight.GradientFormatter as LuceneGradientFormatter
import org.apache.lucene.search.highlight.Highlighter as LuceneClassicHighlighter
import org.apache.lucene.search.highlight.NullFragmenter as LuceneNullFragmenter
import org.apache.lucene.search.highlight.QueryScorer as LuceneQueryScorer
import org.apache.lucene.search.highlight.QueryTermScorer as LuceneQueryTermScorer
import org.apache.lucene.search.highlight.SimpleFragmenter as LuceneSimpleFragmenter
import org.apache.lucene.search.highlight.SimpleHTMLEncoder as LuceneSimpleHTMLEncoder
import org.apache.lucene.search.highlight.SimpleHTMLFormatter as LuceneSimpleHTMLFormatter
import org.apache.lucene.search.highlight.SimpleSpanFragmenter as LuceneSimpleSpanFragmenter
import org.apache.lucene.search.highlight.SpanGradientFormatter as LuceneSpanGradientFormatter
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneClassicHighlighterParityTest {

    private fun toLuceneTokenStream(tokens: List<Token>): TokenStream {
        return object : TokenStream() {
            private val termAttr = addAttribute(CharTermAttribute::class.java)
            private val posIncAttr = addAttribute(PositionIncrementAttribute::class.java)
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
                val tok = tokens[index++]
                termAttr.setEmpty()!!.append(tok.term)
                posIncAttr.positionIncrement = tok.position - prevPos
                prevPos = tok.position
                offsetAttr.setOffset(tok.startOffset, tok.endOffset)
                return true
            }
        }
    }

    @Test
    fun classicHighlighterMarkupAndScoresMatchLucene() {
        val text = "The quick fox ran past another quick brown fox in <search> engine tests & demos!"
        val tokens = StandardAnalyzer.tokenize("body", text)

        val cases: List<Triple<String, Query, LuceneQuery>> = listOf(
            Triple("term", TermQuery("body", "fox"), LuceneTermQuery(LuceneTerm("body", "fox"))),
            Triple(
                "boolean+boost",
                BooleanQuery(
                    listOf(
                        BooleanClause(BoostQuery(TermQuery("body", "quick"), 2.5f), Occur.Should),
                        BooleanClause(TermQuery("body", "engine"), Occur.Should),
                    ),
                ),
                LuceneBooleanQuery.Builder()
                    .add(LuceneBoostQuery(LuceneTermQuery(LuceneTerm("body", "quick")), 2.5f), LuceneBooleanClause.Occur.SHOULD)
                    .add(LuceneTermQuery(LuceneTerm("body", "engine")), LuceneBooleanClause.Occur.SHOULD)
                    .build(),
            ),
            Triple(
                "exactPhrase",
                PhraseQuery("body", listOf("quick", "brown", "fox")),
                LucenePhraseQuery("body", "quick", "brown", "fox"),
            ),
            Triple(
                "prefix+wildcard",
                BooleanQuery(
                    listOf(
                        BooleanClause(PrefixQuery("body", "eng"), Occur.Should),
                        BooleanClause(WildcardQuery("body", "b*wn"), Occur.Should),
                    ),
                ),
                LuceneBooleanQuery.Builder()
                    .add(LucenePrefixQuery(LuceneTerm("body", "eng")), LuceneBooleanClause.Occur.SHOULD)
                    .add(LuceneWildcardQuery(LuceneTerm("body", "b*wn")), LuceneBooleanClause.Occur.SHOULD)
                    .build(),
            ),
            Triple("fuzzy", FuzzyQuery("body", "engne", 1), LuceneFuzzyQuery(LuceneTerm("body", "engne"), 1)),
        )

        for ((label, kq, lq) in cases) {
            // QueryScorer + NullFragmenter + SimpleHTMLEncoder
            val kNull = ClassicHighlighter(SimpleHTMLFormatter(), SimpleHTMLEncoder(), QueryScorer(kq, "body")).apply {
                textFragmenter = NullFragmenter()
            }
            val lNull = LuceneClassicHighlighter(LuceneSimpleHTMLFormatter(), LuceneSimpleHTMLEncoder(), LuceneQueryScorer(lq, "body")).apply {
                textFragmenter = LuceneNullFragmenter()
            }
            assertEquals(lNull.getBestFragment(toLuceneTokenStream(tokens), text), kNull.getBestFragment(tokens, text), "$label NullFrag")

            // QueryScorer + SimpleFragmenter(25) + multi-fragments + separator
            val kSimple = ClassicHighlighter(QueryScorer(kq, "body")).apply {
                textFragmenter = SimpleFragmenter(25)
            }
            val lSimple = LuceneClassicHighlighter(LuceneQueryScorer(lq, "body")).apply {
                textFragmenter = LuceneSimpleFragmenter(25)
            }
            assertEquals(
                lSimple.getBestFragments(toLuceneTokenStream(tokens), text, 3, " ... "),
                kSimple.getBestFragments(tokens, text, 3, " ... "),
                "$label SimpleFrag",
            )

            // SimpleSpanFragmenter + QueryScorer
            val kSpanScorer = QueryScorer(kq, "body")
            val lSpanScorer = LuceneQueryScorer(lq, "body")
            val kSpan = ClassicHighlighter(kSpanScorer).apply {
                textFragmenter = SimpleSpanFragmenter(kSpanScorer, 25)
            }
            val lSpan = LuceneClassicHighlighter(lSpanScorer).apply {
                textFragmenter = LuceneSimpleSpanFragmenter(lSpanScorer, 25)
            }
            assertEquals(
                lSpan.getBestFragments(toLuceneTokenStream(tokens), text, 3, " ... "),
                kSpan.getBestFragments(tokens, text, 3, " ... "),
                "$label SpanFrag",
            )

            // QueryTermScorer
            val kQts = ClassicHighlighter(QueryTermScorer(kq, "body")).apply {
                textFragmenter = SimpleFragmenter(30)
            }
            val lQts = LuceneClassicHighlighter(LuceneQueryTermScorer(lq, "body")).apply {
                textFragmenter = LuceneSimpleFragmenter(30)
            }
            assertEquals(
                lQts.getBestFragments(toLuceneTokenStream(tokens), text, 2, " | "),
                kQts.getBestFragments(tokens, text, 2, " | "),
                "$label QTS",
            )
        }

        // GradientFormatter + SpanGradientFormatter parity
        val kGrad = ClassicHighlighter(
            GradientFormatter(3.0f, "#000000", "#FF0000", "#FFFFFF", "#0000FF"),
            DefaultEncoder(),
            QueryScorer(cases[1].second, "body"),
        ).apply { textFragmenter = NullFragmenter() }
        val lGrad = LuceneClassicHighlighter(
            LuceneGradientFormatter(3.0f, "#000000", "#FF0000", "#FFFFFF", "#0000FF"),
            LuceneDefaultEncoder(),
            LuceneQueryScorer(cases[1].third, "body"),
        ).apply { textFragmenter = LuceneNullFragmenter() }
        assertEquals(lGrad.getBestFragment(toLuceneTokenStream(tokens), text), kGrad.getBestFragment(tokens, text), "Gradient")

        val kSpanGrad = ClassicHighlighter(
            SpanGradientFormatter(3.0f, "#000000", "#FF0000", null, null),
            DefaultEncoder(),
            QueryScorer(cases[1].second, "body"),
        ).apply { textFragmenter = NullFragmenter() }
        val lSpanGrad = LuceneClassicHighlighter(
            LuceneSpanGradientFormatter(3.0f, "#000000", "#FF0000", null, null),
            LuceneDefaultEncoder(),
            LuceneQueryScorer(cases[1].third, "body"),
        ).apply { textFragmenter = LuceneNullFragmenter() }
        assertEquals(lSpanGrad.getBestFragment(toLuceneTokenStream(tokens), text), kSpanGrad.getBestFragment(tokens, text), "SpanGradient")
    }

    @Test
    fun idfWeightedScorersAndMergedFragmentsMatchLucene() {
        val corpus = listOf(
            "common word rare gem shiny gem in a long line of common text",
            "common everyday words only",
            "common line with extra padding and common tokens",
        )
        val kIndex = InMemoryIndex(StandardAnalyzer)
        for ((i, body) in corpus.withIndex()) {
            kIndex.addDocument(Document.of(StringField("id", "$i"), TextField("body", body)))
        }
        val kReader = kIndex.asReader()

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { lAnalyzer ->
                IndexWriter(dir, IndexWriterConfig(lAnalyzer)).use { w ->
                    for ((i, body) in corpus.withIndex()) {
                        w.addDocument(
                            LuceneDocument().apply {
                                add(LuceneStringField("id", "$i", LuceneField.Store.YES))
                                add(LuceneTextField("body", body, LuceneField.Store.NO))
                            },
                        )
                    }
                    w.commit()
                }
                DirectoryReader.open(dir).use { lReader ->
                    val kq = BooleanQuery(
                        listOf(
                            BooleanClause(TermQuery("body", "common"), Occur.Should),
                            BooleanClause(TermQuery("body", "rare"), Occur.Should),
                            BooleanClause(TermQuery("body", "gem"), Occur.Should),
                        ),
                    )
                    val lq = LuceneBooleanQuery.Builder()
                        .add(LuceneTermQuery(LuceneTerm("body", "common")), LuceneBooleanClause.Occur.SHOULD)
                        .add(LuceneTermQuery(LuceneTerm("body", "rare")), LuceneBooleanClause.Occur.SHOULD)
                        .add(LuceneTermQuery(LuceneTerm("body", "gem")), LuceneBooleanClause.Occur.SHOULD)
                        .build()

                    val doc0Tokens = StandardAnalyzer.tokenize("body", corpus[0])

                    val kIdfQts = ClassicHighlighter(QueryTermScorer(kq, kReader, "body")).apply {
                        textFragmenter = SimpleFragmenter(18)
                    }
                    val lIdfQts = LuceneClassicHighlighter(LuceneQueryTermScorer(lq, lReader, "body")).apply {
                        textFragmenter = LuceneSimpleFragmenter(18)
                    }
                    assertEquals(
                        lIdfQts.getBestFragments(toLuceneTokenStream(doc0Tokens), corpus[0], 2, " ... "),
                        kIdfQts.getBestFragments(doc0Tokens, corpus[0], 2, " ... "),
                    )

                    val kIdfQs = ClassicHighlighter(QueryScorer(kq, kReader, "body")).apply {
                        textFragmenter = SimpleFragmenter(18)
                    }
                    val lIdfQs = LuceneClassicHighlighter(LuceneQueryScorer(lq, lReader, "body")).apply {
                        textFragmenter = LuceneSimpleFragmenter(18)
                    }

                    val kFrags = kIdfQs.getBestTextFragments(doc0Tokens, corpus[0], false, 3)
                    val lFrags = lIdfQs.getBestTextFragments(toLuceneTokenStream(doc0Tokens), corpus[0], false, 3)
                    assertEquals(lFrags.size, kFrags.size)
                    for (i in kFrags.indices) {
                        assertEquals(lFrags[i].fragNum, kFrags[i].fragNum)
                        assertEquals(lFrags[i].score, kFrags[i].score, 1e-5f)
                        assertEquals(lFrags[i].toString(), kFrags[i].toString())
                    }
                }
            }
        }
    }
}
