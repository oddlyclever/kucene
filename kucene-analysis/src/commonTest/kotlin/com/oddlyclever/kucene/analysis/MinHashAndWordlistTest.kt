package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MinHashAndWordlistTest {
    @Test
    fun minHashFilterProducesStableBucketsAndSimilarity() {
        val shingle5 = ShingleFilter(minShingleSize = 5, maxShingleSize = 5, outputUnigrams = false)
        val analyzer = AnalyzerChain(
            WhitespaceAnalyzer,
            shingle5,
            MinHashFilter(hashCount = 1, bucketCount = 64, hashSetSize = 1, withRotation = true),
        )
        val docA = "the quick brown fox jumps over the lazy brown dog today"
        val docB = "the quick brown fox leaps over the lazy brown dog today"
        val docC = "unrelated quantum compiler architecture pipeline benchmarks"

        val hA = analyzer.tokenize("f", docA)
        val hB = analyzer.tokenize("f", docB)
        val hC = analyzer.tokenize("f", docC)

        assertEquals(64, hA.size)
        assertTrue(hA.all { it.term.length == 8 && it.position == 0 && it.startOffset == 0 && it.endOffset == docA.length })

        val overlapAB = hA.map { it.term }.zip(hB.map { it.term }).count { (x, y) -> x == y }
        val overlapAC = hA.map { it.term }.zip(hC.map { it.term }).count { (x, y) -> x == y }
        assertTrue(overlapAB > overlapAC, "Near-duplicate overlap $overlapAB should exceed unrelated $overlapAC")

        val multiHash = AnalyzerChain(
            WhitespaceAnalyzer,
            MinHashFilter(hashCount = 3, bucketCount = 8, hashSetSize = 2, withRotation = false),
        )
        val multiTokens = multiHash.tokenize("f", "one two three four five")
        assertTrue(multiTokens.isNotEmpty() && multiTokens.all { it.term.length == 8 && it.position == 0 })

        assertTrue(MinHashFilter().filter(emptyList()).isEmpty())
        assertFailsWith<IllegalArgumentException> { MinHashFilter(hashCount = 0) }
        assertFailsWith<IllegalArgumentException> { MinHashFilter(bucketCount = 0) }
        assertFailsWith<IllegalArgumentException> { MinHashFilter(hashSetSize = 0) }
    }

    @Test
    fun wordlistLoaderParsesWordsSnowballStemDictAndLines() {
        assertEquals(
            setOf("alpha", "beta", "gamma"),
            WordlistLoader.getWordSet("  alpha \n\n beta\r\n  gamma  \n"),
        )
        assertEquals(
            setOf("alpha", "gamma"),
            WordlistLoader.getWordSet("# comment\nalpha\n   # indented not comment\ngamma\n".replace("   # indented not comment\n", "# second\n"), "#"),
        )
        assertEquals(
            setOf("le", "la", "les", "de", "du"),
            WordlistLoader.getSnowballWordSet(" | french articles\nle la les | plural\nde  du\n"),
        )
        assertEquals(
            mapOf("running" to "run", "classes" to "class"),
            WordlistLoader.getStemDict("running\trun\nclasses\tclass\n"),
        )
        assertEquals(
            listOf("first", "second", "third"),
            WordlistLoader.getLines("\uFEFF# header\n\n  first \n# skip\nsecond\nthird\n"),
        )
        assertEquals(emptyList(), WordlistLoader.getLines(""))
    }
}
