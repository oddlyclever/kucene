package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArrayMap
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.cjk.CJKAnalyzer as LuceneCJKAnalyzer
import org.apache.lucene.analysis.cjk.CJKBigramFilter as LuceneCJKBigramFilter
import org.apache.lucene.analysis.cjk.CJKWidthFilter as LuceneCJKWidthFilter
import org.apache.lucene.analysis.core.LowerCaseFilter as LuceneLowerCaseFilter
import org.apache.lucene.analysis.it.ItalianAnalyzer as LuceneItalianAnalyzer
import org.apache.lucene.analysis.nl.DutchAnalyzer as LuceneDutchAnalyzer
import org.apache.lucene.analysis.pt.PortugueseAnalyzer as LucenePortugueseAnalyzer
import org.apache.lucene.analysis.ru.RussianAnalyzer as LuceneRussianAnalyzer
import org.apache.lucene.analysis.standard.StandardTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneMoreLanguagesAndCjkCompatibilityTest {
    @Test
    fun italianPortugueseDutchAndRussianAnalyzersMatchLucene106() {
        val itSamples = listOf(
            "L'albero degli uccelli e le case belle sull'acqua",
            "Dell'arte antica, gli uomini hanno parlato molto bene!",
            "un piccolo cane, due cani piccoli, quattro gatti neri",
            "all'improvviso l'amico è tornato nella città",
            "",
        )
        LuceneItalianAnalyzer().use { lIt ->
            assertMatchesAll(lIt, ItalianAnalyzer(), itSamples, "ItalianAnalyzer")
        }
        val itExcl = CharArraySet(listOf("case", "uccelli"), false)
        LuceneItalianAnalyzer(LuceneItalianAnalyzer.getDefaultStopSet(), itExcl).use { lItExcl ->
            assertMatchesAll(
                lItExcl,
                ItalianAnalyzer(stemExclusions = setOf("case", "uccelli")),
                itSamples,
                "ItalianAnalyzer(excl)",
            )
        }

        val ptSamples = listOf(
            "Os corações grandes e as mãos rápidas dos meninos",
            "Águas claras, ações úteis, cães fiéis e leões ferozes",
            "Não há nada melhor que viajar pelos países lusófonos.",
            "cantando cantaram cantaria cantora cantores",
            "",
        )
        LucenePortugueseAnalyzer().use { lPt ->
            assertMatchesAll(lPt, PortugueseAnalyzer(), ptSamples, "PortugueseAnalyzer")
        }
        val ptExcl = CharArraySet(listOf("grandes", "rapidas"), false)
        LucenePortugueseAnalyzer(LucenePortugueseAnalyzer.getDefaultStopSet(), ptExcl).use { lPtExcl ->
            assertMatchesAll(
                lPtExcl,
                PortugueseAnalyzer(stemExclusions = setOf("grandes", "rapidas")),
                ptSamples,
                "PortugueseAnalyzer(excl)",
            )
        }

        val nlSamples = listOf(
            "De fiets en een ei van het kind met kleine huizen in Amsterdam",
            "De bromfiets rijdt over de brug naast de grachten en molens.",
            "lopen liep gelopen lopende huizen huisjes boeken boekje",
            "café naïve één twee drieënhalf geïnteresseerd",
            "",
        )
        LuceneDutchAnalyzer().use { lNl ->
            assertMatchesAll(lNl, DutchAnalyzer(), nlSamples, "DutchAnalyzer")
        }
        val nlExcl = CharArraySet(listOf("huizen", "kleine"), false)
        LuceneDutchAnalyzer(
            LuceneDutchAnalyzer.getDefaultStopSet(),
            nlExcl,
        ).use { lNlExcl ->
            assertMatchesAll(
                lNlExcl,
                DutchAnalyzer(stemExclusions = setOf("huizen", "kleine")),
                nlSamples,
                "DutchAnalyzer(excl)",
            )
        }
        LuceneDutchAnalyzer(
            LuceneDutchAnalyzer.getDefaultStopSet(),
            CharArraySet.EMPTY_SET,
            CharArrayMap.emptyMap(),
        ).use { lNlNoDict ->
            assertMatchesAll(
                lNlNoDict,
                DutchAnalyzer(stemOverrideDict = emptyMap()),
                nlSamples,
                "DutchAnalyzer(noDict)",
            )
        }

        val ruSamples = listOf(
            "Большие чёрные кошки и ёжики бегают в лесу",
            "Москва и Санкт-Петербург — крупнейшие города России.",
            "программирование программа программный программист",
            "читал читала читали читать чтение",
            "",
        )
        LuceneRussianAnalyzer().use { lRu ->
            assertMatchesAll(lRu, RussianAnalyzer(), ruSamples, "RussianAnalyzer")
        }
        val ruExcl = CharArraySet(listOf("кошки", "лесу"), false)
        LuceneRussianAnalyzer(LuceneRussianAnalyzer.getDefaultStopSet(), ruExcl).use { lRuExcl ->
            assertMatchesAll(
                lRuExcl,
                RussianAnalyzer(stemExclusions = setOf("кошки", "лесу")),
                ruSamples,
                "RussianAnalyzer(excl)",
            )
        }
    }

    @Test
    fun cjkWidthBigramAndAnalyzerMatchLucene106() {
        val cjkSamples = listOf(
            "東京都渋谷区 and 大阪市北区",
            "ＡＢＣＤＥＦ１２３４５ ｶﾞｷﾞｸﾞ ﾊﾟﾋﾟﾌﾟ ｱｲｳｰ ｼﾞｮｳﾎｳ",
            "東京タワー こんにちは世界 한국어 테스트",
            "一",
            "一二三四",
            "ABC 東京 123 大阪 ｶﾀｶﾅ 가나다라",
            "𠮷野家で食べる", // U+20BB7 surrogate Han + Hiragana + Han
            "in and of the 東京",
            "",
        )

        LuceneCJKAnalyzer().use { lCjk ->
            assertMatchesAll(lCjk, CJKAnalyzer(), cjkSamples, "CJKAnalyzer")
        }

        val luceneUnigramAnalyzer = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = StandardTokenizer()
                val width = LuceneCJKWidthFilter(src)
                val lower = LuceneLowerCaseFilter(width)
                val bigram = LuceneCJKBigramFilter(
                    lower,
                    LuceneCJKBigramFilter.HAN or
                        LuceneCJKBigramFilter.HIRAGANA or
                        LuceneCJKBigramFilter.KATAKANA or
                        LuceneCJKBigramFilter.HANGUL,
                    true,
                )
                return TokenStreamComponents(src, bigram)
            }
        }
        val kuceneUnigramAnalyzer = AnalyzerChain(
            base = Uax29StandardTokenizer,
            filters = listOf(
                CJKWidthFilter,
                LowerCaseFilter,
                CJKBigramFilter(outputUnigrams = true),
            ),
        )
        luceneUnigramAnalyzer.use { lUni ->
            assertMatchesAll(lUni, kuceneUnigramAnalyzer, cjkSamples, "CJKBigramFilter(outputUnigrams=true)")
        }

        // Check selective script flags (HAN only, disabling Katakana/Hangul/Hiragana)
        val luceneHanOnly = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = StandardTokenizer()
                val width = LuceneCJKWidthFilter(src)
                val lower = LuceneLowerCaseFilter(width)
                val bigram = LuceneCJKBigramFilter(lower, LuceneCJKBigramFilter.HAN, false)
                return TokenStreamComponents(src, bigram)
            }
        }
        val kuceneHanOnly = AnalyzerChain(
            base = Uax29StandardTokenizer,
            filters = listOf(
                CJKWidthFilter,
                LowerCaseFilter,
                CJKBigramFilter(flags = CJKBigramFilter.HAN, outputUnigrams = false),
            ),
        )
        luceneHanOnly.use { lHan ->
            assertMatchesAll(lHan, kuceneHanOnly, cjkSamples, "CJKBigramFilter(HAN)")
        }
    }

    private fun assertMatchesAll(
        lAnalyzer: LuceneAnalyzer,
        kAnalyzer: Analyzer,
        samples: List<String>,
        label: String,
    ) {
        for (text in samples) {
            assertEquals(
                tokenizeWithLucene(lAnalyzer, "body", text),
                kAnalyzer.tokenize("body", text),
                "$label mismatch for <$text>",
            )
        }
    }

    private fun tokenizeWithLucene(
        analyzer: LuceneAnalyzer,
        field: String,
        text: String,
    ): List<Token> {
        val tokens = mutableListOf<Token>()
        analyzer.tokenStream(field, text).use { ts ->
            val termAttr = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
            val offsetAttr = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var position = -1
            while (ts.incrementToken()) {
                position += posIncAttr.positionIncrement
                tokens.add(
                    Token(
                        term = termAttr.toString(),
                        position = position,
                        startOffset = offsetAttr.startOffset(),
                        endOffset = offsetAttr.endOffset(),
                    ),
                )
            }
            ts.end()
        }
        return tokens
    }
}
