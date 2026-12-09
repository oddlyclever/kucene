package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.WildcardQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClassicHighlighterTest {

    @Test
    fun formattersAndEncodersMatchSpec() {
        val tg = TokenGroup()
        assertEquals("plain", SimpleHTMLFormatter().highlightTerm("plain", tg))
        tg.addToken(Token("alpha", 0, 0, 5), 1.5f)
        assertEquals("<B>alpha</B>", SimpleHTMLFormatter().highlightTerm("alpha", tg))
        assertEquals("<em>alpha</em>", SimpleHTMLFormatter("<em>", "</em>").highlightTerm("alpha", tg))

        // Overlapping tokens in TokenGroup share widest match bounds and cumulative score
        val overlap = TokenGroup()
        val first = Token("new", 0, 0, 3)
        val second = Token("nyc", 0, 0, 8)
        assertFalse(overlap.apply { addToken(first, 0f) }.isDistinct(second))
        overlap.addToken(second, 2.0f)
        assertEquals(2, overlap.getNumTokens())
        assertEquals(0, overlap.getStartOffset())
        assertEquals(8, overlap.getEndOffset())
        assertEquals(2.0f, overlap.getTotalScore())
        assertEquals("<B>new york</B>", SimpleHTMLFormatter().highlightTerm("new york", overlap))

        // GradientFormatter & SpanGradientFormatter
        val gf = GradientFormatter(2.0f, "#000000", "#FF0000", "#000000", "#0000FF")
        val fullTg = TokenGroup().apply { addToken(Token("hit", 0, 0, 3), 2.0f) }
        assertEquals("<font color=\"#FF0000\" bgcolor=\"#0000FF\" >hit</font>", gf.highlightTerm("hit", fullTg))

        val sgf = SpanGradientFormatter(2.0f, "#000000", "#FF0000", null, null)
        assertEquals("<span style=\"color: #FF0000; \">hit</span>", sgf.highlightTerm("hit", fullTg))

        assertFailsWith<IllegalArgumentException> {
            GradientFormatter(1.0f, "#FFF", "#000000", null, null)
        }
        assertEquals(0xFF, GradientFormatter.hexToInt("FF"))

        // Encoders
        assertEquals("a < b & c", DefaultEncoder().encodeText("a < b & c"))
        assertEquals(
            "&quot;&amp;&lt;&gt;&#x27;&#x2F;",
            SimpleHTMLEncoder().encodeText("\"&<>'/"),
        )
    }

    @Test
    fun queryScorerPositionSensitivityFragmentersAndMergeContiguous() {
        val text = "quick fox and another quick brown fox jumped far beyond the lazy hound"

        // Phrase query only highlights tokens forming the phrase, ignoring standalone "quick" and "fox"
        val phrase = PhraseQuery("body", listOf("quick", "brown", "fox"))
        val phraseScorer = QueryScorer(phrase, "body")
        val hPhrase = ClassicHighlighter(SimpleHTMLFormatter("[", "]"), DefaultEncoder(), phraseScorer).apply {
            textFragmenter = NullFragmenter()
        }
        assertEquals(
            "quick fox and another [quick] [brown] [fox] jumped far beyond the lazy hound",
            hPhrase.getBestFragment(StandardAnalyzer, "body", text),
        )

        // Position-sensitive SpanNearQuery ignores out-of-window "fox"
        val spanNear = SpanNearQuery(listOf(SpanTermQuery("body", "brown"), SpanTermQuery("body", "fox")), slop = 0, inOrder = true)
        val spanScorer = QueryScorer(spanNear, "body")
        val hSpan = ClassicHighlighter(spanScorer).apply {
            textFragmenter = SimpleSpanFragmenter(spanScorer, fragmentSize = 25)
        }
        val frags = hSpan.getBestFragments(StandardAnalyzer, "body", text, maxNumFragments = 3)
        assertTrue(frags.isNotEmpty())
        assertFalse(frags.any { it.contains("<B>fox</B> and") })
        assertTrue(frags.any { it.contains("<B>brown</B> <B>fox</B>") })

        // Multiple fragments with separator & mergeContiguousFragments=true vs false
        val termQ = BooleanQuery(
            listOf(
                BooleanClause(BoostQuery(TermQuery("body", "quick"), 2f), Occur.Should),
                BooleanClause(TermQuery("body", "hound"), Occur.Should),
                BooleanClause(TermQuery("body", "another"), Occur.MustNot),
            ),
        )
        val hMulti = ClassicHighlighter(QueryScorer(termQ, "body")).apply {
            textFragmenter = SimpleFragmenter(20)
        }
        val unmerged = hMulti.getBestTextFragments(
            StandardAnalyzer.tokenize("body", text),
            text,
            mergeContiguousFragments = false,
            maxNumFragments = 4,
        )
        val merged = hMulti.getBestTextFragments(
            StandardAnalyzer.tokenize("body", text),
            text,
            mergeContiguousFragments = true,
            maxNumFragments = 4,
        )
        assertTrue(unmerged.size >= merged.size)
        val joined = hMulti.getBestFragments(StandardAnalyzer, "body", text, maxNumFragments = 3, separator = " ... ")
        assertTrue(joined.contains("<B>quick</B>"))
        assertTrue(joined.contains("<B>hound</B>"))

        // Multi-term expansion toggle
        val prefixQ = PrefixQuery("body", "jump")
        val expandingScorer = QueryScorer(prefixQ, "body")
        assertNotNull(ClassicHighlighter(expandingScorer).getBestFragment(StandardAnalyzer, "body", text))
        val nonExpandingScorer = QueryScorer(prefixQ, "body").apply { expandMultiTermQuery = false }
        assertNull(ClassicHighlighter(nonExpandingScorer).getBestFragment(StandardAnalyzer, "body", text))

        // Invalid offsets throw InvalidTokenOffsetsException
        assertFailsWith<InvalidTokenOffsetsException> {
            ClassicHighlighter(QueryTermScorer(TermQuery("body", "abc"))).getBestFragment(
                listOf(Token("abc", 0, 0, 10)),
                "abc",
            )
        }
    }

    @Test
    fun queryTermScorerAndIdfWeightingWorkOverIndexReader() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(Document.of(StringField("id", "0"), TextField("body", "rare common text")))
        index.addDocument(Document.of(StringField("id", "1"), TextField("body", "common words only")))
        index.addDocument(Document.of(StringField("id", "2"), TextField("body", "common everyday doc")))

        val reader = index.asReader()
        val q = BooleanQuery(
            listOf(
                BooleanClause(TermQuery("body", "rare"), Occur.Should),
                BooleanClause(TermQuery("body", "common"), Occur.Should),
                BooleanClause(WildcardQuery("body", "wor*"), Occur.Should),
                BooleanClause(FuzzyQuery("body", "rarely", 2), Occur.Should),
            ),
        )
        val extracted = QueryTermExtractor.getIdfWeightedTerms(q, reader, "body").associateBy { it.term }
        assertTrue(extracted.getValue("rare").weight > extracted.getValue("common").weight)

        val qts = QueryTermScorer(q, reader, "body")
        val qs = QueryScorer(q, reader, "body")
        val fragText = "common"
        val fragTextRare = "rare"
        val commonScore = ClassicHighlighter(qts).getBestTextFragments(
            StandardAnalyzer.tokenize("body", fragText),
            fragText,
            false,
            1,
        )[0].score
        val rareScore = ClassicHighlighter(qs).getBestTextFragments(
            StandardAnalyzer.tokenize("body", fragTextRare),
            fragTextRare,
            false,
            1,
        )[0].score
        assertTrue(rareScore > commonScore)

        // Encoder + formatter integration in full HTML output
        val htmlDoc = "if (a < b && b > 0) return \"ok\""
        val hHtml = ClassicHighlighter(
            SimpleHTMLFormatter("<mark>", "</mark>"),
            SimpleHTMLEncoder(),
            QueryTermScorer(TermQuery("body", "return")),
        ).apply {
            textFragmenter = NullFragmenter()
        }
        assertEquals(
            "if (a &lt; b &amp;&amp; b &gt; 0) <mark>return</mark> &quot;ok&quot;",
            hHtml.getBestFragment(StandardAnalyzer, "body", htmlDoc),
        )
    }
}
