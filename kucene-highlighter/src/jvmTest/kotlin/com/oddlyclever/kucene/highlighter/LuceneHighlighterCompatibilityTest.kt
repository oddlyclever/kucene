package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.TermQuery
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.highlight.Highlighter as LuceneHighlighter
import org.apache.lucene.search.highlight.NullFragmenter
import org.apache.lucene.search.highlight.QueryScorer
import org.apache.lucene.search.highlight.SimpleHTMLFormatter
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneHighlighterCompatibilityTest {
    @Test
    fun termQueryHighlightMatchesLucene() {
        val text = "Socket timeout on retry after socket reconnect"
        val kResult = Highlighter().highlight("body", text, TermQuery("body", "socket"))
        val lResult = luceneHighlight(text, LuceneTermQuery(Term("body", "socket")))
        assertEquals(lResult, kResult)
    }

    @Test
    fun booleanQueryHighlightMatchesLucene() {
        val text = "ERROR authentication timeout during healthcheck"
        val kQuery = BooleanQuery.of(
            BooleanClause(TermQuery("body", "authentication"), Occur.Must),
            BooleanClause(TermQuery("body", "timeout"), Occur.Should),
            BooleanClause(TermQuery("body", "healthcheck"), Occur.MustNot),
        )
        val lQuery = LuceneBooleanQuery.Builder()
            .add(LuceneTermQuery(Term("body", "authentication")), LuceneBooleanClause.Occur.MUST)
            .add(LuceneTermQuery(Term("body", "timeout")), LuceneBooleanClause.Occur.SHOULD)
            .add(LuceneTermQuery(Term("body", "healthcheck")), LuceneBooleanClause.Occur.MUST_NOT)
            .build()

        assertEquals(
            luceneHighlight(text, lQuery),
            Highlighter().highlight("body", text, kQuery),
        )
    }

    @Test
    fun phraseQueryHighlightMatchesLucene() {
        val text = "socket timeout happened before socket reset"
        val kQuery = PhraseQuery("body", listOf("socket", "timeout"), slop = 0)
        val lQuery = LucenePhraseQuery.Builder()
            .add(Term("body", "socket"))
            .add(Term("body", "timeout"))
            .build()

        assertEquals(
            luceneHighlight(text, lQuery),
            Highlighter().highlight("body", text, kQuery),
        )
    }

    @Test
    fun reversedSloppyPhraseHighlightMatchesLucene() {
        val text = "socket timeout happened before reset"
        // Exact (slop=0) does not match reversed terms; slop=2 matches in both SloppyPhraseMatcher and QueryScorer.
        // (Lucene's classic QueryScorer converts PhraseQuery to an unordered SpanNearQuery where slop=1 also matches.)
        val k0 = PhraseQuery("body", listOf("timeout", "socket"), slop = 0)
        val l0 = LucenePhraseQuery.Builder()
            .setSlop(0)
            .add(Term("body", "timeout"))
            .add(Term("body", "socket"))
            .build()
        assertEquals(luceneHighlight(text, l0), Highlighter().highlight("body", text, k0))

        val k2 = PhraseQuery("body", listOf("timeout", "socket"), slop = 2)
        val l2 = LucenePhraseQuery.Builder()
            .setSlop(2)
            .add(Term("body", "timeout"))
            .add(Term("body", "socket"))
            .build()
        assertEquals(luceneHighlight(text, l2), Highlighter().highlight("body", text, k2))
    }

    @Test
    fun boostAndFilterQueriesHighlightLikeLucene() {
        val text = "socket timeout happened before reset"
        val kQuery = BooleanQuery.of(
            BooleanClause(BoostQuery(TermQuery("body", "timeout"), 2.5f), Occur.Must),
            BooleanClause(TermQuery("body", "socket"), Occur.Filter),
        )
        val lQuery = LuceneBooleanQuery.Builder()
            .add(LuceneBoostQuery(LuceneTermQuery(Term("body", "timeout")), 2.5f), LuceneBooleanClause.Occur.MUST)
            .add(LuceneTermQuery(Term("body", "socket")), LuceneBooleanClause.Occur.FILTER)
            .build()

        assertEquals(luceneHighlight(text, lQuery), Highlighter().highlight("body", text, kQuery))
    }

    private fun luceneHighlight(
        text: String,
        query: org.apache.lucene.search.Query,
    ): String {
        LuceneStandardAnalyzer().use { analyzer ->
            val highlighter = LuceneHighlighter(SimpleHTMLFormatter("<b>", "</b>"), QueryScorer(query, "body"))
            highlighter.textFragmenter = NullFragmenter()
            return highlighter.getBestFragment(analyzer, "body", text) ?: text
        }
    }
}
