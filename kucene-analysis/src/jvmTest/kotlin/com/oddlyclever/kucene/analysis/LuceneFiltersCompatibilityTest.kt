package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.Tokenizer
import org.apache.lucene.analysis.core.KeywordAnalyzer as LuceneKeywordAnalyzer
import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.en.EnglishAnalyzer as LuceneEnglishAnalyzer
import org.apache.lucene.analysis.en.EnglishPossessiveFilter as LuceneEnglishPossessiveFilter
import org.apache.lucene.analysis.en.PorterStemFilter as LucenePorterStemFilter
import org.apache.lucene.analysis.miscellaneous.ASCIIFoldingFilter as LuceneASCIIFoldingFilter
import org.apache.lucene.analysis.miscellaneous.SetKeywordMarkerFilter
import org.apache.lucene.analysis.ngram.EdgeNGramTokenFilter as LuceneEdgeNGramTokenFilter
import org.apache.lucene.analysis.ngram.NGramTokenFilter as LuceneNGramTokenFilter
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneFiltersCompatibilityTest {

    private val stemWords = listOf(
        "caresses", "ponies", "ties", "caress", "cats", "feed", "agreed", "plastered", "bled",
        "motoring", "sing", "conflated", "troubled", "sized", "hopping", "tanned", "falling", "hissing",
        "fizzed", "failing", "filing", "happy", "sky", "relational", "conditional", "rational",
        "valenci", "hesitanci", "digitizer", "conformabli", "radicalli", "differentli", "vileli",
        "analogousli", "vietnamization", "predication", "operator", "feudalism", "decisiveness",
        "hopefulness", "callousness", "formaliti", "sensitiviti", "sensibiliti", "triplicate",
        "formative", "formalize", "electriciti", "electrical", "hopeful", "goodness", "revival",
        "allowance", "inference", "airliner", "gyroscopic", "adjustable", "defensible", "irritant",
        "replacement", "adjustment", "dependent", "adoption", "homologou", "communism", "activate",
        "angulariti", "homologous", "effective", "bowdlerize", "probate", "rate", "cease",
        "controll", "roll", "generalizations", "oscillators", "connections", "connective",
        "connected", "connecting", "archaeology", "analogies", "running", "runner", "ran", "is",
        "as", "a", "be", "yes", "news", "ss", "sss", "abilities", "ability", "eed", "ing", "ed",
        "skies", "dying", "lying", "flies", "agree", "ion", "station", "nation", "ization", "y",
        "ys", "yy", "boys", "toy", "enjoy", "sweetly", "quickly", "searching", "indexed", "queries",
        "documents", "tokenization", "analyzers", "highlighting", "relevance", "multiplatform",
    )

    private val foldingSamples = listOf(
        "café naïve résumé façade",
        "Ærøskøbing Straße ﬁnancial œuvre",
        "Ångström ① ② ½ ™ « quoted »",
        "Zürich Kraków Dvořák Łódź",
        "plain ascii stays",
        "",
    )

    @Test
    fun porterStemFilterMatchesLucene() {
        val text = stemWords.joinToString(" ")
        assertEquals(
            lucene(text) { LucenePorterStemFilter(it) },
            AnalyzerChain(WhitespaceAnalyzer, PorterStemFilter()).tokenize("body", text),
        )
    }

    @Test
    fun porterStemExclusionsMatchLuceneKeywordMarker() {
        val text = "running connections generalizations"
        val exclusions = setOf("connections")
        assertEquals(
            lucene(text) { LucenePorterStemFilter(SetKeywordMarkerFilter(it, CharArraySet(exclusions, false))) },
            AnalyzerChain(WhitespaceAnalyzer, PorterStemFilter(exclusions)).tokenize("body", text),
        )
    }

    @Test
    fun asciiFoldingFilterMatchesLucene() {
        for (preserve in listOf(false, true)) {
            for (text in foldingSamples) {
                assertEquals(
                    lucene(text) { LuceneASCIIFoldingFilter(it, preserve) },
                    AnalyzerChain(WhitespaceAnalyzer, ASCIIFoldingFilter(preserve)).tokenize("body", text),
                    "preserveOriginal=$preserve, <$text>",
                )
            }
        }
    }

    @Test
    fun foldingTableCoversEveryBmpCharLikeLucene() {
        val output = CharArray(8)
        for (code in 0x80..0xFFFF) {
            val ch = code.toChar()
            val length = LuceneASCIIFoldingFilter.foldToASCII(charArrayOf(ch), 0, output, 0, 1)
            assertEquals(String(output, 0, length), foldToAscii(ch.toString()), "U+%04X".format(code))
        }
    }

    @Test
    fun englishPossessiveFilterMatchesLucene() {
        val text = "John's dogs' Mary’s CAT'S it＇s s 's"
        assertEquals(
            lucene(text) { LuceneEnglishPossessiveFilter(it) },
            AnalyzerChain(WhitespaceAnalyzer, EnglishPossessiveFilter).tokenize("body", text),
        )
    }

    @Test
    fun englishAnalyzerMatchesLucene() {
        val samples = listOf(
            "The quick brown foxes are jumping over the lazy dogs",
            "Connections between relational databases and generalizations of indexing",
            "ERROR 504: socket timeouts on retrying during handshakes",
            "",
        )
        LuceneEnglishAnalyzer().use { lucene ->
            for (text in samples) {
                assertEquals(tokens(lucene, text), EnglishAnalyzer().tokenize("body", text), "<$text>")
            }
        }
    }

    @Test
    fun nGramTokenFilterMatchesLucene() {
        val text = "a ab abc abcdef 😀x😀 hello"
        for ((min, max) in listOf(1 to 1, 1 to 2, 2 to 3, 3 to 5)) {
            for (preserve in listOf(false, true)) {
                assertEquals(
                    lucene(text) { LuceneNGramTokenFilter(it, min, max, preserve) },
                    AnalyzerChain(WhitespaceAnalyzer, NGramTokenFilter(min, max, preserve)).tokenize("body", text),
                    "min=$min max=$max preserveOriginal=$preserve",
                )
            }
        }
    }

    @Test
    fun edgeNGramTokenFilterMatchesLucene() {
        val text = "a ab abc abcdef 😀x😀 hello"
        for ((min, max) in listOf(1 to 1, 1 to 3, 2 to 4, 4 to 6)) {
            for (preserve in listOf(false, true)) {
                assertEquals(
                    lucene(text) { LuceneEdgeNGramTokenFilter(it, min, max, preserve) },
                    AnalyzerChain(WhitespaceAnalyzer, EdgeNGramTokenFilter(min, max, preserve)).tokenize("body", text),
                    "min=$min max=$max preserveOriginal=$preserve",
                )
            }
        }
    }

    @Test
    fun keywordAnalyzerEmptyTextMatchesLucene() {
        LuceneKeywordAnalyzer().use { lucene ->
            assertEquals(tokens(lucene, ""), KeywordAnalyzer.tokenize("id", ""))
        }
    }

    @Test
    fun unicodeTokenizationAndFoldingMatchLucene() {
        val text = "a\u00A0b c\u2007d e\u3000f \uD840\uDC00\uD840\uDC01x \uD801\uDC00BC ΣΟΦΟΣ İSTANBUL"
        org.apache.lucene.analysis.core.WhitespaceAnalyzer().use {
            assertEquals(tokens(it, text), WhitespaceAnalyzer.tokenize("body", text), "WhitespaceAnalyzer")
        }
        org.apache.lucene.analysis.core.SimpleAnalyzer().use {
            assertEquals(tokens(it, text), SimpleAnalyzer.tokenize("body", text), "SimpleAnalyzer")
        }
        assertEquals(
            lucene(text) { org.apache.lucene.analysis.LowerCaseFilter(it) },
            AnalyzerChain(WhitespaceAnalyzer, LowerCaseFilter).tokenize("body", text),
            "LowerCaseFilter",
        )
    }

    private fun lucene(text: String, filters: (TokenStream) -> TokenStream): List<Token> {
        val analyzer = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val tokenizer: Tokenizer = WhitespaceTokenizer()
                return TokenStreamComponents(tokenizer, filters(tokenizer))
            }
        }
        return analyzer.use { tokens(it, text) }
    }

    private fun tokens(analyzer: LuceneAnalyzer, text: String): List<Token> {
        val out = mutableListOf<Token>()
        analyzer.tokenStream("body", text).use { ts ->
            val term = ts.addAttribute(CharTermAttribute::class.java)
            val posInc = ts.addAttribute(PositionIncrementAttribute::class.java)
            val offset = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var position = -1
            while (ts.incrementToken()) {
                position += posInc.positionIncrement
                out.add(Token(term.toString(), position, offset.startOffset(), offset.endOffset()))
            }
            ts.end()
        }
        return out
    }
}
