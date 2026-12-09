package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WordFormAndFactoriesTest {
    private val aff = """
        SET UTF-8
        NEEDAFFIX N
        FORBIDDENWORD X
        PFX U Y 1
        PFX U 0 un .
        SFX S Y 1
        SFX S 0 s [^s]
        SFX D Y 1
        SFX D 0 ed .
    """.trimIndent()

    private val dic = """
        3
        work/USD
        walk/SD
        bound/N
    """.trimIndent()

    @Test
    fun hunspellWordFormGeneratorExpandAndCompress() {
        val dict = HunspellDictionary.fromStrings(aff, dic)
        val generator = HunspellWordFormGenerator(dict)
        val hunspell = Hunspell(dict)

        val workForms = hunspell.getAllWordForms("work").map { it.word }.toSet()
        assertEquals(
            setOf("work", "works", "worked", "unwork", "unworks", "unworked"),
            workForms,
        )

        val allGenerated = ArrayList<String>()
        generator.generateAllSimpleWords({ allGenerated.add(it.word) })
        assertTrue("walks" in allGenerated)
        assertTrue("walked" in allGenerated)
        assertTrue("bound" !in allGenerated) // NEEDAFFIX excluded as bare form

        assertNull(generator.compress(emptyList()))
        assertFailsWith<IllegalArgumentException> {
            generator.compress(listOf("work"), forbidden = setOf("work"))
        }

        val compressed = hunspell.compress(listOf("walk", "walks", "walked"))
        assertNotNull(compressed)
        assertTrue(compressed.entriesToEdit.isNotEmpty() || compressed.entriesToAdd.isNotEmpty())

        val compressedWithForbidden = generator.compress(
            words = listOf("play", "plays"),
            forbidden = setOf("played"),
        )
        assertNotNull(compressedWithForbidden)
        assertTrue("played" !in compressedWithForbidden.extraGeneratedWords)
    }

    @Test
    fun keywordTokenizerAndCsvUtil() {
        val kw = KeywordTokenizer()
        assertEquals(listOf(""), kw.tokenize("f", "").map { it.term })
        val tok = kw.tokenize("f", "Hello, World! 123").single()
        assertEquals("Hello, World! 123", tok.term)
        assertEquals(0, tok.startOffset)
        assertEquals(17, tok.endOffset)
        assertFailsWith<IllegalArgumentException> { KeywordTokenizer(bufferSize = 0) }

        assertContentEquals(arrayOf("a", "b,c", "d\"e", "f"), CSVUtil.parse("a,\"b,c\",d\"\"e,f"))
        assertContentEquals(emptyArray(), CSVUtil.parse("a,\"unclosed"))
        assertEquals("plain", CSVUtil.quoteEscape("plain"))
        assertEquals("\"a,b\"", CSVUtil.quoteEscape("a,b"))
        assertEquals("\"a\"\"b,c\"", CSVUtil.quoteEscape("a\"b,c"))
    }

    @Test
    fun customAnalyzerResolvesAllNewlyRegisteredFactories() {
        val kw = CustomAnalyzer.builder().withTokenizer("keyword").addTokenFilter("uppercase").build()
        assertEquals(listOf("HELLO WORLD"), kw.tokenize("f", "Hello World").map { it.term })

        val revPath = CustomAnalyzer.builder().withTokenizer("reversepathhierarchy").build()
        assertTrue(revPath.tokenize("f", "/a/b/c").isNotEmpty())

        val filterSamples = listOf(
            "englishminimalstem" to ("dogs" to "dog"),
            "scandinavianfolding" to ("blåbær" to "blabar"),
            "germannormalization" to ("äpfel" to "apfel"),
            "greeklowercase" to ("ΣΟΦΟΣ" to "σοφοσ"),
            "turkishlowercase" to ("İSTANBUL" to "istanbul"),
            "elision" to ("l'avion" to "avion"),
            "arabicnormalization" to ("إسلام" to "اسلام"),
        )
        for ((filterName, pair) in filterSamples) {
            val (input, expected) = pair
            val a = CustomAnalyzer.builder()
                .withTokenizer("whitespace")
                .addTokenFilter(filterName)
                .build()
            assertEquals(listOf(expected), a.tokenize("f", input).map { it.term }, "Failed factory: $filterName")
        }

        val withParams = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("keepword", mapOf("words" to "alpha,gamma"))
            .addTokenFilter("codepointcount", mapOf("min" to "5", "max" to "5"))
            .addTokenFilter("commongrams", mapOf("words" to "alpha"))
            .addTokenFilter("fixbrokenoffsets")
            .build()
        assertEquals(listOf("alpha", "alpha_gamma", "gamma"), withParams.tokenize("f", "alpha beta gamma").map { it.term })

        val concat = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("concatenategraph", mapOf("preserveSep" to "false"))
            .build()
        assertEquals(listOf("alphabet"), concat.tokenize("f", "alpha bet").map { it.term })

        val stemFactories = listOf(
            "arabicstem", "armenianstem", "basquestem", "bengalistem", "brazilianstem",
            "bulgarianstem", "catalanstem", "czechstem", "danishstem", "dutchstem",
            "estonianstem", "finnishstem", "frenchlightstem", "germanlightstem", "greekstem",
            "hindistem", "hungarianstem", "indonesianstem", "irishstem", "italianlightstem",
            "latvianstem", "lithuanianstem", "nepalistem", "norwegianstem", "persianstem",
            "portugueselightstem", "romanianstem", "russianstem", "serbianstem", "soranistem",
            "spanishlightstem", "swedishstem", "tamilstem", "telugustem", "turkishstem",
        )
        for (name in stemFactories) {
            val a = CustomAnalyzer.builder().withTokenizer("whitespace").addTokenFilter(name).build()
            assertEquals(1, a.tokenize("f", "testing").size, "Failed factory: $name")
        }
    }
}
