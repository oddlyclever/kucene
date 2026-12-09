package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StempelAndPolishTest {
    @Test
    fun diffExecAndApplyRoundTrip() {
        val diff = StempelDiff()
        val pairs = listOf(
            "running" to "run",
            "teacher" to "teach",
            "domach" to "dom",
            "książkami" to "książka",
            "samochodów" to "samochód",
            "walked" to "walk",
            "make" to "making",
            "same" to "same",
        )
        for ((word, stem) in pairs) {
            val patch = diff.exec(word, stem)
            val sb = StringBuilder(word)
            StempelDiff.apply(sb, patch)
            assertEquals(stem, sb.toString(), "Patch '$patch' failed for $word -> $stem")
        }

        val emptyPatch = diff.exec("", "abc")
        val sbEmpty = StringBuilder("")
        StempelDiff.apply(sbEmpty, emptyPatch)
        assertEquals("", sbEmpty.toString())
        StempelDiff.apply(StringBuilder("test"), null)
    }

    @Test
    fun trieMultiTrieOptimizersAndBinaryRoundTrip() {
        val diff = StempelDiff()
        val entries = listOf(
            "dom" to "dom",
            "domu" to "dom",
            "domy" to "dom",
            "domach" to "dom",
            "domami" to "dom",
            "szkoła" to "szkoła",
            "szkoły" to "szkoła",
            "szkole" to "szkoła",
            "szkół" to "szkoła",
        )

        val trie = StempelTrie(forward = true)
        val multi = StempelMultiTrie2(forward = true)
        for ((word, stem) in entries) {
            val cmd = if (word == stem) "-a" else diff.exec(word, stem)
            trie.add(word, cmd)
            multi.add(word, cmd)
            assertEquals(cmd, trie.getFully(word)?.toString())
            assertEquals(cmd, multi.getFully(word).toString())
        }
        assertNotNull(trie.getAll("domach"))
        assertTrue(trie.getCells() > 0)
        assertTrue(trie.getCellsPnt() > 0)
        assertTrue(trie.getCellsVal() > 0)

        for (reducer in listOf(
            StempelReduce(),
            StempelLift(true),
            StempelLift(false),
            StempelOptimizer(),
            StempelOptimizer2(),
            StempelGener(),
        )) {
            val reduced = trie.reduce(reducer)
            assertTrue(reduced.getCells() >= 0)
        }

        val tableLines = listOf(
            "dom dom domu domy domach domami",
            "szkoła szkoły szkole szkół",
            "czytać czyta czytam czytamy czytają",
        )
        for (method in listOf("-02E", "02", "-0M2L", "M2")) {
            val compiled = StempelTableCompiler.compile(method, tableLines)
            val stemmer = StempelStemmer(compiled)
            assertEquals("dom", stemmer.stem("domach"), "method=$method")
            assertEquals("szkoła", stemmer.stem("szkół"), "method=$method")
            assertEquals("czytać", stemmer.stem("czytają"), "method=$method")
        }
        val lossyBytes = StempelTableCompiler.compile("-012LG", tableLines)
        assertNotNull(StempelStemmer(lossyBytes).stem("domach"))
    }

    @Test
    fun stempelFilterPolishAnalyzerAndGalicianFactories() {
        val bytes = StempelTableCompiler.compile(
            "-0M2L",
            listOf(
                "dom dom domu domy domach",
                "ksiażka książki książce książek",
                "kota kot koty kotów",
            ),
        )
        val stemmer = StempelStemmer(bytes)
        assertNull(stemmer.stem(""))

        assertFailsWith<IllegalArgumentException> {
            StempelFilter(stemmer, minLength = 0)
        }

        val filter = StempelFilter(stemmer, minLength = 4, exclusions = setOf("domy"))
        assertEquals(emptyList(), filter.filter(emptyList()))
        val out = filter.filter(WhitespaceAnalyzer.tokenize("f", "dom domy domach"))
        assertEquals(listOf("dom", "domy", "dom"), out.map { it.term })

        val analyzer = PolishAnalyzer(bytes, stemExclusionSet = setOf("książce"))
        val analyzed = analyzer.tokenize("body", "Jest w Domach duże książce.")
        assertEquals(listOf("dom", "duże", "książce"), analyzed.map { it.term })

        val gaFull = CustomAnalyzer.builder()
            .withTokenizer("standard")
            .addTokenFilter("lowercase")
            .addTokenFilter("galicianstem")
            .build()
        val gaMin = CustomAnalyzer.builder()
            .withTokenizer("standard")
            .addTokenFilter("lowercase")
            .addTokenFilter("galicianminimalstem")
            .build()
        assertEquals(listOf("cas"), gaFull.tokenize("f", "casas").map { it.term }.map { it.take(3) })
        assertEquals(listOf("casa"), gaMin.tokenize("f", "casas").map { it.term })
    }
}
