package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CommonAnalysisFactoriesTest {

    @Test
    fun baseAndHelperClassesWork() {
        val baseCf = object : BaseCharFilter() {
            override fun filter(input: String): FilteredText {
                addOffCorrectMap(3, 2)
                return FilteredText(input, ::correctOffset)
            }
        }
        val filtered = baseCf.filter("abcde")
        assertEquals(1, filtered.correctOffset(1))
        assertEquals(5, filtered.correctOffset(3))

        val compoundBase = object : CompoundWordTokenFilterBase(
            dictionary = setOf("foot", "ball"),
            minWordSize = 4,
            minSubwordSize = 2,
            maxSubwordSize = 10,
        ) {
            override fun decompose(token: Token, output: MutableList<Token>) {
                if (token.term == "football") {
                    output.add(token.copy(term = "foot", positionLength = 1))
                    output.add(token.copy(term = "ball", positionLength = 1))
                }
            }
        }
        assertEquals(
            listOf("football", "foot", "ball"),
            compoundBase.filter(listOf(Token("football", 0, 0, 8))).map { it.term },
        )

        assertEquals(listOf("alpha", "beta"), WhitespaceTokenizer.tokenize("f", "alpha  beta\t").map { it.term })

        val emailImpl = UAX29URLEmailTokenizerImpl()
        val typed = emailImpl.tokenizeWithTypes("mail test@example.com now")
        assertEquals(listOf("mail", "test@example.com", "now"), typed.map { it.token.term })
        assertTrue(typed[1].type == "<EMAIL>")

        val hexEnc = object : AbstractEncoder() {
            override fun encode(text: String): ByteArray = text.encodeToByteArray()
        }
        assertContentEquals("bc".encodeToByteArray(), hexEnc.encode("abcd".toCharArray(), 1, 2))

        val rslpStep = object : RSLPStemmerBase() {
            val step = Step(
                name = "plural",
                rules = listOf(Rule("s", min = 3, replacement = "", exceptions = setOf("lápis"))),
                minLength = 4,
            )
        }.step
        assertEquals("casa", rslpStep.apply("casas"))
        assertEquals("lápis", rslpStep.apply("lápis"))

        val synMap = SynonymMap.SolrSynonymParser(dedup = true, expand = true).apply {
            addRules("fast => quick, rapid")
        }.build()
        val synFilter = SynonymFilter(synMap)
        assertEquals(listOf("quick", "rapid"), synFilter.filter(listOf(Token("fast", 0, 0, 4))).map { it.term })

        val loader = FilesystemResourceLoader(
            baseDirectory = "cfg",
            resources = mapOf("cfg/stop.txt" to "# comment\nthe\nand\n"),
        )
        assertEquals(listOf("the", "and"), loader.findLines("stop.txt"))
        assertFailsWith<IllegalArgumentException> { loader.openResource("missing.txt") }
    }

    @Test
    fun coreMiscLanguageAndPatternFactoriesWork() {
        assertEquals(listOf("abc"), LowerCaseFilterFactory().create().filter(listOf(Token("ABC", 0, 0, 3))).map { it.term })
        assertEquals(listOf("ABC"), UpperCaseFilterFactory().create().filter(listOf(Token("abc", 0, 0, 3))).map { it.term })
        assertEquals(
            listOf("cafe"),
            ASCIIFoldingFilterFactory(mapOf("preserveOriginal" to "false")).create().filter(listOf(Token("café", 0, 0, 4))).map { it.term },
        )
        assertEquals(
            listOf("cat"),
            LengthFilterFactory(mapOf("min" to "2", "max" to "4")).create().filter(listOf(Token("a", 0, 0, 1), Token("cat", 1, 2, 5), Token("zebra1", 2, 6, 12))).map { it.term },
        )
        assertEquals(
            listOf("cat"),
            CodepointCountFilterFactory(mapOf("min" to "2", "max" to "4")).create().filter(listOf(Token("a", 0, 0, 1), Token("cat", 1, 2, 5))).map { it.term },
        )
        assertEquals(
            listOf("cba"),
            ReverseStringFilterFactory().create().filter(listOf(Token("abc", 0, 0, 3))).map { it.term },
        )
        assertEquals(
            listOf("one", "one two", "two"),
            ShingleFilterFactory(mapOf("minShingleSize" to "2", "maxShingleSize" to "2")).create()
                .filter(listOf(Token("one", 0, 0, 3), Token("two", 1, 4, 7))).map { it.term },
        )
        assertEquals(
            listOf("a", "ab", "b"),
            NGramFilterFactory(mapOf("minGramSize" to "1", "maxGramSize" to "2")).create()
                .filter(listOf(Token("ab", 0, 0, 2))).map { it.term },
        )
        assertEquals(
            listOf("a", "ab"),
            EdgeNGramTokenizerFactory(mapOf("minGramSize" to "1", "maxGramSize" to "2")).create()
                .tokenize("f", "abc").map { it.term },
        )
        assertEquals(
            "hello earth",
            PatternReplaceCharFilterFactory(mapOf("pattern" to "world", "replacement" to "earth")).create().filter("hello world").text,
        )
        assertEquals(
            "hello",
            HTMLStripCharFilterFactory().create().filter("<b>hello</b>").text.trim(),
        )
        assertEquals(
            "oe",
            MappingCharFilterFactory(mapOf("mapping" to "ö=>oe")).create().filter("ö").text,
        )
        assertEquals(
            listOf("foo", "bar", "foo_bar"),
            WhitespaceTokenizerFactory(mapOf("rule" to "unicode")).create().tokenize("f", "foo\u00A0bar foo_bar").map { it.term },
        )
        assertEquals(
            listOf("a", "a/b", "a/b/c"),
            PathHierarchyTokenizerFactory(mapOf("delimiter" to "/")).create().tokenize("f", "a/b/c").map { it.term },
        )
        assertEquals(
            listOf("Camel", "Case"),
            WordDelimiterGraphFilterFactory().create().filter(listOf(Token("CamelCase", 0, 0, 9))).map { it.term },
        )
        assertEquals(
            listOf("foo", "foo_bar", "bar"),
            CommonGramsFilterFactory(mapOf("words" to "foo")).create()
                .filter(listOf(Token("foo", 0, 0, 3), Token("bar", 1, 4, 7))).map { it.term },
        )
        assertEquals(
            listOf("running", "jumping"),
            StopFilterFactory(mapOf("words" to "the,and")).create()
                .filter(listOf(Token("running", 0, 0, 7), Token("the", 1, 8, 11), Token("jumping", 2, 12, 19))).map { it.term },
        )
        assertEquals(
            listOf("keep"),
            KeepWordFilterFactory(mapOf("words" to "keep")).create()
                .filter(listOf(Token("keep", 0, 0, 4), Token("drop", 1, 5, 9))).map { it.term },
        )
        assertEquals(
            listOf("ab"),
            TruncateTokenFilterFactory(mapOf("prefixLength" to "2")).create().filter(listOf(Token("abcd", 0, 0, 4))).map { it.term },
        )

        // Language factories
        assertEquals(listOf("haus"), GermanLightStemFilterFactory().create().filter(listOf(Token("häuser", 0, 0, 6))).map { it.term })
        assertEquals(listOf("ami"), ElisionFilterFactory(mapOf("articles" to "l")).create().filter(listOf(Token("l'ami", 0, 0, 5))).map { it.term })
        assertEquals(listOf("istanbul"), TurkishLowerCaseFilterFactory().create().filter(listOf(Token("İSTANBUL", 0, 0, 8))).map { it.term })
        assertEquals(listOf("kralj"), SerbianNormalizationFilterFactory(mapOf("haircut" to "regular")).create().filter(listOf(Token("краљ", 0, 0, 4))).map { it.term })

        // Payloads & synonyms
        val delimitedPayload = DelimitedPayloadTokenFilterFactory(mapOf("encoder" to "integer")).createAttributed()
        val pOut = delimitedPayload.filter(listOf(Token("foo|7", 0, 0, 5).toAttributed()))
        assertEquals("foo", pOut.single().token.term)
        assertEquals(7, PayloadHelper.decodeInt(pOut.single().payload!!))

        val synFactory = SynonymGraphFilterFactory(mapOf("synonyms" to "big => large"))
        assertEquals(listOf("large"), synFactory.create().filter(listOf(Token("big", 0, 0, 3))).map { it.term })

        val loader = FilesystemResourceLoader(resources = mapOf("w2v.txt" to "2 2\ncat 1.0 0.0\nkitten 0.99 0.14\n"))
        val w2vFactory = Word2VecSynonymFilterFactory(mapOf("model" to "w2v.txt"))
        w2vFactory.inform(loader)
        assertTrue(w2vFactory.create().filter(listOf(Token("cat", 0, 0, 3))).any { it.term == "kitten" })

        assertFailsWith<IllegalArgumentException> { LowerCaseFilterFactory(mapOf("extra" to "1")) }
    }
}
