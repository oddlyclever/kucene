package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.Tokenizer
import org.apache.lucene.analysis.core.KeywordTokenizer as LuceneKeywordTokenizer
import org.apache.lucene.analysis.core.LetterTokenizer as LuceneLetterTokenizer
import org.apache.lucene.analysis.core.StopAnalyzer as LuceneStopAnalyzer
import org.apache.lucene.analysis.core.UnicodeWhitespaceAnalyzer as LuceneUnicodeWhitespaceAnalyzer
import org.apache.lucene.analysis.core.UnicodeWhitespaceTokenizer as LuceneUnicodeWhitespaceTokenizer
import org.apache.lucene.analysis.core.UpperCaseFilter as LuceneUpperCaseFilter
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.StopFilter as LuceneStopFilter
import org.apache.lucene.analysis.miscellaneous.ConcatenateGraphFilter as LuceneConcatenateGraphFilter
import org.apache.lucene.analysis.miscellaneous.ConditionalTokenFilter as LuceneConditionalTokenFilter
import org.apache.lucene.analysis.miscellaneous.FixBrokenOffsetsFilter as LuceneFixBrokenOffsetsFilter
import org.apache.lucene.analysis.ngram.EdgeNGramTokenizer as LuceneEdgeNGramTokenizer
import org.apache.lucene.analysis.ngram.NGramTokenizer as LuceneNGramTokenizer
import org.apache.lucene.analysis.pattern.SimplePatternSplitTokenizer as LuceneSimplePatternSplitTokenizer
import org.apache.lucene.analysis.pattern.SimplePatternTokenizer as LuceneSimplePatternTokenizer
import org.apache.lucene.analysis.synonym.SynonymGraphFilter as LuceneSynonymGraphFilter
import org.apache.lucene.analysis.synonym.SynonymMap as LuceneSynonymMap
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import org.apache.lucene.util.CharsRef
import org.apache.lucene.util.automaton.Operations
import org.apache.lucene.util.automaton.RegExp
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneTokenizersAndGraphFiltersParityTest {
    private data class RichToken(
        val term: String,
        val position: Int,
        val positionLength: Int,
        val startOffset: Int,
        val endOffset: Int,
    )

    private fun toRich(tokens: List<Token>): List<RichToken> =
        tokens.map { RichToken(it.term, it.position, it.positionLength, it.startOffset, it.endOffset) }

    private fun tokenizeRichLucene(analyzer: LuceneAnalyzer, field: String, text: String): List<RichToken> {
        val out = ArrayList<RichToken>()
        analyzer.tokenStream(field, text).use { ts ->
            val termAttr = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
            val posLenAttr = ts.addAttribute(PositionLengthAttribute::class.java)
            val offsetAttr = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var pos = -1
            while (ts.incrementToken()) {
                pos += posIncAttr.positionIncrement
                out.add(
                    RichToken(
                        term = termAttr.toString(),
                        position = pos,
                        positionLength = posLenAttr.positionLength,
                        startOffset = offsetAttr.startOffset(),
                        endOffset = offsetAttr.endOffset(),
                    ),
                )
            }
            ts.end()
        }
        return out
    }

    private fun assertParity(label: String, text: String, kucene: Analyzer, lucene: LuceneAnalyzer) {
        assertEquals(
            tokenizeRichLucene(lucene, "f", text),
            toRich(kucene.tokenize("f", text)),
            "Parity mismatch for $label on '$text'",
        )
    }

    @Test
    fun ngramAndEdgeNgramTokenizersMatchLucene() {
        val samples = listOf("abcde", "a", "foo\uD83D\uDE00bar", "")
        val luceneNgram = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = LuceneNGramTokenizer(2, 4)
                return TokenStreamComponents(src)
            }
        }
        val kuceneNgram = NGramTokenizer(2, 4)
        for (s in samples) {
            assertParity("NGramTokenizer(2,4)", s, kuceneNgram, luceneNgram)
        }

        val luceneWordNgram = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = object : LuceneNGramTokenizer(2, 3) {
                    override fun isTokenChar(chr: Int): Boolean = !Character.isWhitespace(chr)
                }
                return TokenStreamComponents(src)
            }
        }
        val kuceneWordNgram = NGramTokenizer(2, 3) { cp -> cp >= 0x10000 || !com.oddlyclever.kucene.isLuceneWhitespace(cp.toChar()) }
        assertParity("NGramTokenizer-word", "abc de\tfgh", kuceneWordNgram, luceneWordNgram)

        val luceneEdge = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = object : LuceneEdgeNGramTokenizer(1, 4) {
                    override fun isTokenChar(chr: Int): Boolean = Character.isLetterOrDigit(chr)
                }
                return TokenStreamComponents(src)
            }
        }
        val kuceneEdge = EdgeNGramTokenizer(1, 4) { cp ->
            com.oddlyclever.kucene.isLetterOrDigitCodePoint(cp)
        }
        for (s in listOf("hello-world!", "abc", "x1 y234", "")) {
            assertParity("EdgeNGramTokenizer(1,4)", s, kuceneEdge, luceneEdge)
        }
    }

    @Test
    fun letterUnicodeWhitespaceStopUpperCaseAndConditionalMatchLucene() {
        val luceneLetter = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents =
                TokenStreamComponents(LuceneLetterTokenizer())
        }
        for (s in listOf("Hello123 world! cafe\u0301", "x".repeat(300), "foo-bar_baz", "")) {
            assertParity("LetterTokenizer", s, LetterTokenizer, luceneLetter)
        }

        val luceneUniWsTok = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents =
                TokenStreamComponents(LuceneUnicodeWhitespaceTokenizer())
        }
        val luceneUniWsAnalyzer = LuceneUnicodeWhitespaceAnalyzer()
        for (s in listOf("a\u00A0b\u2007c\u202Fd\u3000e\u0085f", "  one\ttwo\nthree  ", "")) {
            assertParity("UnicodeWhitespaceTokenizer", s, UnicodeWhitespaceTokenizer, luceneUniWsTok)
            assertParity("UnicodeWhitespaceAnalyzer", s, UnicodeWhitespaceAnalyzer, luceneUniWsAnalyzer)
        }

        val luceneStop = LuceneStopAnalyzer(CharArraySet(EnglishStopWords, false))
        val kuceneStop = StopAnalyzer()
        for (s in listOf("The quick brown fox jumps over the lazy dog", "and or the", "")) {
            assertParity("StopAnalyzer", s, kuceneStop, luceneStop)
        }

        val luceneUpper = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = LuceneWhitespaceTokenizer()
                return TokenStreamComponents(src, LuceneUpperCaseFilter(src))
            }
        }
        val kuceneUpper = AnalyzerChain(WhitespaceAnalyzer, UpperCaseFilter)
        for (s in listOf("Foo bar baz ß Σ σ ς", "hello\uD83D\uDE00world")) {
            assertParity("UpperCaseFilter", s, kuceneUpper, luceneUpper)
        }

        val luceneConditional = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = LuceneWhitespaceTokenizer()
                val termAttr = src.addAttribute(CharTermAttribute::class.java)
                val cond = object : LuceneConditionalTokenFilter(src, { LuceneUpperCaseFilter(it) }) {
                    override fun shouldFilter(): Boolean = termAttr.length > 3
                }
                return TokenStreamComponents(src, cond)
            }
        }
        val kuceneConditional = AnalyzerChain(
            WhitespaceAnalyzer,
            ConditionalTokenFilter(UpperCaseFilter) { it.term.length > 3 },
        )
        assertParity("ConditionalTokenFilter-upper", "the quick brown fox jumps in the park", kuceneConditional, luceneConditional)

        val stopSet = CharArraySet(listOf("stop", "the"), false)
        val luceneCondStop = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = LuceneWhitespaceTokenizer()
                val termAttr = src.addAttribute(CharTermAttribute::class.java)
                val cond = object : LuceneConditionalTokenFilter(src, { LuceneStopFilter(it, stopSet) }) {
                    override fun shouldFilter(): Boolean = termAttr.toString() == "the" || termAttr.toString() == "stop"
                }
                return TokenStreamComponents(src, cond)
            }
        }
        val kuceneCondStop = AnalyzerChain(
            WhitespaceAnalyzer,
            ConditionalTokenFilter(StopFilter(setOf("stop", "the"))) {
                it.term == "stop" || it.term == "the"
            },
        )
        assertParity("ConditionalTokenFilter-stop", "keep the quick stop fox", kuceneCondStop, luceneCondStop)
    }

    @Test
    fun fixBrokenOffsetsMatchesLucene() {
        val luceneTok = object : Tokenizer() {
            private val items = listOf(
                Triple("a", 2, 5),
                Triple("b", 1, 4),
                Triple("c", 3, 6),
                Triple("d", 6, 9),
            )
            private var idx = 0
            private val termAtt = addAttribute(CharTermAttribute::class.java)
            private val offsetAtt = addAttribute(OffsetAttribute::class.java)
            override fun incrementToken(): Boolean {
                if (idx >= items.size) return false
                clearAttributes()
                val (t, s, e) = items[idx++]
                termAtt.append(t)
                offsetAtt.setOffset(s, e)
                return true
            }
            override fun reset() {
                super.reset()
                idx = 0
            }
        }
        val luceneOut = ArrayList<RichToken>()
        LuceneFixBrokenOffsetsFilter(luceneTok).use { ts ->
            val termAtt = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAtt = ts.addAttribute(PositionIncrementAttribute::class.java)
            val posLenAtt = ts.addAttribute(PositionLengthAttribute::class.java)
            val offsetAtt = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var pos = -1
            while (ts.incrementToken()) {
                pos += posIncAtt.positionIncrement
                luceneOut.add(RichToken(termAtt.toString(), pos, posLenAtt.positionLength, offsetAtt.startOffset(), offsetAtt.endOffset()))
            }
            ts.end()
        }
        val kuceneOut = toRich(
            FixBrokenOffsetsFilter.filter(
                listOf(
                    Token("a", 0, 2, 5),
                    Token("b", 1, 1, 4),
                    Token("c", 2, 3, 6),
                    Token("d", 3, 6, 9),
                ),
            ),
        )
        assertEquals(luceneOut, kuceneOut)
    }

    @Test
    fun concatenateGraphFilterMatchesLucene() {
        val synBuilder = LuceneSynonymMap.Builder(true)
        synBuilder.add(CharsRef("fast"), CharsRef("quick"), true)
        synBuilder.add(CharsRef("ny"), CharsRef("new\u0000york"), true)
        val luceneSynMap = synBuilder.build()

        val kSynMap = SynonymMap.Builder().apply {
            add("fast", "quick", includeOrig = true)
            add("ny", "new\u0000york", includeOrig = true)
        }.build()

        fun makeLuceneGraph(preserveSep: Boolean, preservePosInc: Boolean): LuceneAnalyzer =
            object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val src = LuceneWhitespaceTokenizer()
                    val filtered: TokenStream = LuceneSynonymGraphFilter(src, luceneSynMap, true)
                    val stopped: TokenStream = LuceneStopFilter(filtered, CharArraySet(listOf("the"), false))
                    val concat = LuceneConcatenateGraphFilter(
                        stopped,
                        preserveSep,
                        preservePosInc,
                        LuceneConcatenateGraphFilter.DEFAULT_MAX_GRAPH_EXPANSIONS,
                    )
                    return TokenStreamComponents(src, concat)
                }
            }

        for (preserveSep in listOf(true, false)) {
            for (preservePosInc in listOf(true, false)) {
                val kAnalyzer = AnalyzerChain(
                    WhitespaceAnalyzer,
                    SynonymGraphFilter(kSynMap),
                    StopFilter(setOf("the")),
                    ConcatenateGraphFilter(preserveSep, preservePosInc),
                )
                val lAnalyzer = makeLuceneGraph(preserveSep, preservePosInc)
                for (text in listOf("fast fox", "the fast fox", "fast the fox", "visit ny today")) {
                    assertParity("ConcatenateGraph(sep=$preserveSep,pos=$preservePosInc)", text, kAnalyzer, lAnalyzer)
                }
            }
        }

        // Separator escaping when input contains U+001F
        val luceneEsc = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = LuceneKeywordTokenizer()
                return TokenStreamComponents(src, LuceneConcatenateGraphFilter(src))
            }
        }
        val kuceneEsc = AnalyzerChain(KeywordAnalyzer, ConcatenateGraphFilter())
        assertParity("ConcatenateGraph-escape", "a\u001Fb\u001Fc", kuceneEsc, luceneEsc)
    }

    @Test
    fun simplePatternAndSplitTokenizersMatchLucene() {
        val patternCases = listOf(
            "a|ab" to listOf("ab", "aaab", "aba", ""),
            "[a-z]+|[0-9]+" to listOf("foo123bar--baz42", "!!", "a1b2c"),
            "\"foo\"(bar)?" to listOf("foofoobar baz foo"),
            "\\w+" to listOf("hello_world 123-456 test"),
            "<1-12>" to listOf("x12y3z19w0"),
        )
        for ((pat, inputs) in patternCases) {
            val dfa = Operations.determinize(RegExp(pat).toAutomaton(), Operations.DEFAULT_DETERMINIZE_WORK_LIMIT)
            val lAnalyzer = object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents =
                    TokenStreamComponents(LuceneSimplePatternTokenizer(dfa))
            }
            val kAnalyzer = SimplePatternTokenizer(pat)
            for (input in inputs) {
                assertParity("SimplePatternTokenizer($pat)", input, kAnalyzer, lAnalyzer)
            }
        }

        val splitCases = listOf(
            ", *|;" to listOf(",one,  two;three;", "plain", ";;", ""),
            "\\s+" to listOf("  alpha\tbeta\ngamma  "),
            "a|ab" to listOf("xabyabcz"),
        )
        for ((pat, inputs) in splitCases) {
            val lAnalyzer = object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents =
                    TokenStreamComponents(LuceneSimplePatternSplitTokenizer(pat))
            }
            val kAnalyzer = SimplePatternSplitTokenizer(pat)
            for (input in inputs) {
                assertParity("SimplePatternSplitTokenizer($pat)", input, kAnalyzer, lAnalyzer)
            }
        }
    }
}
