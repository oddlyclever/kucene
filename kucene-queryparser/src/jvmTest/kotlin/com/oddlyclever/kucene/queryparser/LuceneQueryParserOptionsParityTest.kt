package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.LowerCaseFilter
import org.apache.lucene.analysis.TokenFilter
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.standard.StandardTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queryparser.classic.QueryParser as LuceneQueryParser
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Classic query parser settings behave as Apache Lucene's do: the same queries match the same documents,
 * in the same order, with the same scores, and the same inputs are rejected.
 */
class LuceneQueryParserOptionsParityTest {
    private val texts = listOf(
        "socket timeout on retry during handshake",
        "socket read timeout healthcheck failed",
        "authentication token expired after reconnect",
        "fast socket retry with quick backoff",
        "quick socket-timeout recovery",
        "timeouts and retries were slow",
        "wi-fi socket dropped during handshake",
        "the quick brown fox jumps over the lazy dog",
    )

    /** Lucene's StandardAnalyzer splits on the same boundaries as Kucene's core StandardAnalyzer for this corpus. */
    private val kAnalyzer: Analyzer = StandardAnalyzer

    /** Emits "fast" at the same position as every "quick", like a synonym filter. */
    private val kSynonyms: Analyzer = Analyzer { field, text ->
        StandardAnalyzer.tokenize(field, text).flatMap { t ->
            if (t.term == "quick") listOf(t, Token("fast", t.position, t.startOffset, t.endOffset)) else listOf(t)
        }
    }

    private class LuceneSynonymFilter(input: TokenStream) : TokenFilter(input) {
        private val term = addAttribute(CharTermAttribute::class.java)
        private val posInc = addAttribute(PositionIncrementAttribute::class.java)
        private var pending = false

        override fun incrementToken(): Boolean {
            if (pending) {
                pending = false
                term.setEmpty().append("fast")
                posInc.positionIncrement = 0
                return true
            }
            if (!input.incrementToken()) return false
            if (term.toString() == "quick") pending = true
            return true
        }

        override fun reset() {
            super.reset()
            pending = false
        }
    }

    private val lSynonyms = object : LuceneAnalyzer() {
        override fun createComponents(fieldName: String): TokenStreamComponents {
            val tok = StandardTokenizer()
            return TokenStreamComponents(tok, LuceneSynonymFilter(LowerCaseFilter(tok)))
        }
    }

    private data class Case(
        val query: String,
        val configure: (QueryParser, LuceneQueryParser) -> Unit = { _, _ -> },
    )

    private fun runCases(kIndexAnalyzer: Analyzer, lAnalyzer: LuceneAnalyzer, cases: List<Case>) {
        val kucene = InMemoryIndex(analyzer = kIndexAnalyzer)
        texts.forEachIndexed { i, t -> kucene.addDocument(Document.of(StringField("id", "d$i"), TextField("body", t))) }
        ByteBuffersDirectory().use { dir ->
            IndexWriter(dir, IndexWriterConfig(lAnalyzer)).use { w ->
                texts.forEachIndexed { i, t ->
                    w.addDocument(
                        LuceneDocument().apply {
                            add(LuceneStringField("id", "d$i", LuceneField.Store.YES))
                            add(LuceneTextField("body", t, LuceneField.Store.NO))
                        },
                    )
                }
            }
            DirectoryReader.open(dir).use { reader ->
                val searcher = IndexSearcher(reader)
                val stored = searcher.storedFields()
                for (case in cases) {
                    val kParser = QueryParser("body", kIndexAnalyzer)
                    val lParser = LuceneQueryParser("body", lAnalyzer)
                    case.configure(kParser, lParser)
                    val lResult = runCatching { lParser.parse(case.query) }
                    val kResult = runCatching { kParser.parse(case.query) }
                    if (lResult.isFailure) {
                        assertTrue(kResult.isFailure, "Lucene rejects <${case.query}> but Kucene parsed ${kResult.getOrNull()}")
                        assertTrue(kResult.exceptionOrNull() is QueryParseException, "<${case.query}>: ${kResult.exceptionOrNull()}")
                        continue
                    }
                    val kQuery = kResult.getOrElse { fail("Lucene parses <${case.query}> as ${lResult.getOrNull()} but Kucene threw $it") }
                    val lHits = searcher.search(lResult.getOrThrow(), 20).scoreDocs.map { stored.document(it.doc).get("id") to it.score }
                    val kHits = kucene.search(kQuery, topN = 20).scoreDocs.map { kucene.document(it.docId).get("id") to it.score.toFloat() }
                    assertEquals(lHits.map { it.first }.toSet(), kHits.map { it.first }.toSet(), "matches for <${case.query}>")
                    val lScores = lHits.toMap()
                    for ((id, score) in kHits) {
                        val expected = lScores.getValue(id)
                        assertTrue(abs(expected - score) <= 1e-4f * maxOf(1f, abs(expected)), "score of $id for <${case.query}>: Lucene $expected, Kucene $score")
                    }
                }
            }
        }
    }

    @Test
    fun optionsMatchLucene() {
        runCases(
            kAnalyzer,
            LuceneStandardAnalyzer(),
            listOf(
                Case("*eout"),
                Case("?ocket"),
                Case("*eout") { k, l -> k.allowLeadingWildcard = true; l.allowLeadingWildcard = true },
                Case("?ocket retry") { k, l -> k.allowLeadingWildcard = true; l.allowLeadingWildcard = true },
                Case("socket-timeout"),
                Case("socket-timeout") { k, l -> k.splitOnWhitespace = true; l.splitOnWhitespace = true; k.autoGeneratePhraseQueries = true; l.autoGeneratePhraseQueries = true },
                Case("wi-fi handshake") { k, l -> k.splitOnWhitespace = true; l.splitOnWhitespace = true; k.autoGeneratePhraseQueries = true; l.autoGeneratePhraseQueries = true },
                Case("\"socket retry\""),
                Case("\"socket retry\"") { k, l -> k.phraseSlop = 2; l.phraseSlop = 2 },
                Case("\"socket retry\"~0") { k, l -> k.phraseSlop = 2; l.phraseSlop = 2 },
                Case("timout~"),
                Case("timout~") { k, l -> k.fuzzyPrefixLength = 3; l.fuzzyPrefixLength = 3 },
                Case("timout~") { k, l -> k.fuzzyMinSim = 1f; l.fuzzyMinSim = 1f },
                Case("tmeout~") { k, l -> k.fuzzyMinSim = 1f; l.fuzzyMinSim = 1f },
                Case("socket timeout") { k, l -> k.splitOnWhitespace = false; l.splitOnWhitespace = false },
                Case("socket timeout") { k, l -> k.splitOnWhitespace = true; l.splitOnWhitespace = true },
                Case("socket timeout retry") { k, l -> k.splitOnWhitespace = true; l.splitOnWhitespace = true },
                Case("socket timeout retry") { k, l -> k.splitOnWhitespace = false; l.splitOnWhitespace = false },
                Case("+socket -healthcheck timeout") { k, l -> k.splitOnWhitespace = false; l.splitOnWhitespace = false },
                Case("socket timeout") { k, l -> k.defaultOperator = DefaultOperator.And; l.defaultOperator = LuceneQueryParser.Operator.AND },
                Case("socket retry OR handshake") { k, l -> k.defaultOperator = DefaultOperator.And; l.defaultOperator = LuceneQueryParser.Operator.AND },
                Case("sock* ret*") { k, l ->
                    k.multiTermRewriteMethod = com.oddlyclever.kucene.MultiTermRewrite.ScoringBoolean
                    l.multiTermRewriteMethod = org.apache.lucene.search.MultiTermQuery.SCORING_BOOLEAN_REWRITE
                },
                Case("t?meout* [a TO h]") { k, l ->
                    k.multiTermRewriteMethod = com.oddlyclever.kucene.MultiTermRewrite.ScoringBoolean
                    l.multiTermRewriteMethod = org.apache.lucene.search.MultiTermQuery.SCORING_BOOLEAN_REWRITE
                },
                Case("/ti.*/ sock*") { k, l ->
                    k.multiTermRewriteMethod = com.oddlyclever.kucene.MultiTermRewrite.TopTermsScoringBoolean(2)
                    l.multiTermRewriteMethod = org.apache.lucene.search.MultiTermQuery.TopTermsScoringBooleanQueryRewrite(2)
                },
                Case("sock* ret*") { k, l ->
                    k.multiTermRewriteMethod = com.oddlyclever.kucene.MultiTermRewrite.TopTermsBlendedFreqScoring(3)
                    l.multiTermRewriteMethod = org.apache.lucene.search.MultiTermQuery.TopTermsBlendedFreqScoringRewrite(3)
                },
                Case("socket timeout") { k, l ->
                    k.splitOnWhitespace = false
                    k.defaultOperator = DefaultOperator.And
                    l.splitOnWhitespace = false
                    l.defaultOperator = LuceneQueryParser.Operator.AND
                },
            ),
        )
    }

    @Test
    fun synonymsScoreLikeLucene() {
        runCases(
            kSynonyms,
            lSynonyms,
            listOf(
                Case("quick"),
                Case("quick socket"),
                Case("\"quick socket\""),
                Case("quick socket") { k, l -> k.defaultOperator = DefaultOperator.And; l.defaultOperator = LuceneQueryParser.Operator.AND },
                Case("quick socket") { k, l -> k.splitOnWhitespace = true; l.splitOnWhitespace = true },
            ),
        )
    }
}
