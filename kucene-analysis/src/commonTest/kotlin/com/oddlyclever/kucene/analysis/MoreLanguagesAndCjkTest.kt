package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals

class MoreLanguagesAndCjkTest {
    @Test
    fun italianAnalyzerElidesStopsAndStems() {
        val it = ItalianAnalyzer()
        val tokens = it.tokenize("body", "L'albero grande e le case belle")
        assertEquals(listOf("alber", "grand", "case", "belle"), tokens.map { it.term })
        assertEquals(listOf("case"), ItalianAnalyzer(stemExclusions = setOf("case")).tokenize("b", "case").map { it.term })
    }

    @Test
    fun portugueseAnalyzerStripsStopsAndStems() {
        val pt = PortugueseAnalyzer()
        val tokens = pt.tokenize("body", "Os corações grandes e as mãos rápidas")
        assertEquals(listOf("coraca", "grand", "mao", "rapid"), tokens.map { it.term })
        assertEquals(listOf("grandes"), PortugueseAnalyzer(stemExclusions = setOf("grandes")).tokenize("b", "grandes").map { it.term })
    }

    @Test
    fun dutchAnalyzerAppliesStemDictStopsAndSnowballStemming() {
        val nl = DutchAnalyzer()
        assertEquals(
            listOf("fiets", "eier", "kinder", "klein", "huiz"),
            nl.tokenize("body", "de fiets en een ei van het kind met kleine huizen").map { it.term },
        )
        assertEquals(
            listOf("huizen"),
            DutchAnalyzer(stemExclusions = setOf("huizen")).tokenize("b", "huizen").map { it.term },
        )
    }

    @Test
    fun russianAnalyzerFoldsYoAndStems() {
        val ru = RussianAnalyzer()
        val tokens = ru.tokenize("body", "Большие чёрные кошки и ёжики в лесу")
        assertEquals(listOf("больш", "черн", "кошк", "ежик", "лес"), tokens.map { it.term })
        assertEquals(listOf("кошки"), RussianAnalyzer(stemExclusions = setOf("кошки")).tokenize("b", "кошки").map { it.term })
    }

    @Test
    fun cjkWidthFilterNormalizesFullwidthAndHalfwidthKatakana() {
        val chain = AnalyzerChain(
            base = WhitespaceAnalyzer,
            filters = listOf(CJKWidthFilter),
        )
        assertEquals(
            listOf("ABC", "123", "ガギグ", "パピプ", "アイウ"),
            chain.tokenize("body", "ＡＢＣ １２３ ｶﾞｷﾞｸﾞ ﾊﾟﾋﾟﾌﾟ ｱｲｳ").map { it.term },
        )
    }

    @Test
    fun cjkBigramFilterAndAnalyzerProduceBigramsAndUnigrams() {
        val analyzer = CJKAnalyzer()
        assertEquals(
            listOf("東京", "京都", "大阪"),
            analyzer.tokenize("body", "東京都 and 大阪").map { it.term },
        )
        // Stopword 'and' leaves a position increment gap preserved in positions
        val stopTokens = analyzer.tokenize("body", "東京都 and 大阪")
        assertEquals(listOf(0, 1, 3), stopTokens.map { it.position })

        val withUnigrams = AnalyzerChain(
            base = Uax29StandardTokenizer,
            filters = listOf(CJKWidthFilter, LowerCaseFilter, CJKBigramFilter(outputUnigrams = true)),
        )
        assertEquals(
            listOf("東", "東京", "京", "京都", "都"),
            withUnigrams.tokenize("body", "東京都").map { it.term },
        )
        assertEquals(
            listOf(0, 0, 1, 1, 2),
            withUnigrams.tokenize("body", "東京都").map { it.position },
        )
    }
}
