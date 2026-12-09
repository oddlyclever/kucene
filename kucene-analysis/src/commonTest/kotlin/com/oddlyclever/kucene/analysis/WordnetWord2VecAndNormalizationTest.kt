package com.oddlyclever.kucene.analysis

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WordnetWord2VecAndNormalizationTest {
    @Test
    fun wordnetSynonymParserExpandAndContract() {
        val rules = """
            s(100000001,1,'car',n,1,0).
            s(100000001,2,'automobile',n,1,0).
            s(100000001,3,'motor vehicle',n,1,0).
            s(100000002,1,'writer''s block',n,1,0).
            s(100000002,2,'block',n,1,0).
        """.trimIndent()

        val expanded = WordnetSynonymParser(dedup = true, expand = true, analyzer = WhitespaceAnalyzer).parse(rules)
        val filterExp = SynonymGraphFilter(expanded, ignoreCase = false)
        val tokensExp = filterExp.filter(WhitespaceAnalyzer.tokenize("f", "fast car today"))
        assertEquals(listOf("fast", "automobile", "motor", "car", "vehicle", "today"), tokensExp.map { it.term })

        val collapsed = SynonymMap.WordnetSynonymParser(dedup = true, expand = false, analyzer = WhitespaceAnalyzer).parse(rules)
        val filterCol = SynonymGraphFilter(collapsed, ignoreCase = false)
        val tokensCol = filterCol.filter(WhitespaceAnalyzer.tokenize("f", "fast automobile and writer's block"))
        assertEquals(listOf("fast", "car", "and", "writer's", "block"), tokensCol.map { it.term })

        assertFailsWith<IllegalArgumentException> {
            WordnetSynonymParser().parse("bad")
        }
    }

    @Test
    fun word2VecModelProviderAndFilter() {
        val textModel = """
            4 3
            king 1.0 0.0 0.0
            monarch 0.98 0.2 0.0
            ruler 0.90 0.43 0.0
            apple 0.0 0.0 1.0
        """.trimIndent()
        val model = Word2VecModel.parseDl4jText(textModel)
        assertEquals(4, model.size)
        assertEquals(3, model.dimension)
        assertNull(model.vectorValue("unknown"))

        val provider = Word2VecSynonymProvider(model)
        val syns = provider.getSynonyms("king", maxSynonymsPerTerm = 2, minAcceptedSimilarity = 0.9f)
        assertEquals(listOf("monarch", "ruler"), syns.map { it.term })
        assertTrue(syns[0].boost > syns[1].boost && abs(syns[0].boost - 0.99f) < 0.01f)

        val b64Model = Word2VecModel.parseDl4jText("b64:a2luZw== 1.0 0.0\nb64:cXVlZW4= 0.95 0.31".let { "2 2\n$it" })
        val b64Syns = Word2VecSynonymProvider(b64Model).getSynonyms("king", 1, 0.9f)
        assertEquals(listOf("queen"), b64Syns.map { it.term })

        val filter = Word2VecSynonymFilter(provider, maxSynonymsPerTerm = 1, minAcceptedSimilarity = 0.9f)
        val out = filter.filter(WhitespaceAnalyzer.tokenize("body", "the king spoke"))
        assertEquals(listOf("the", "king", "monarch", "spoke"), out.map { it.term })
        assertEquals(listOf(0, 1, 1, 2), out.map { it.position })
    }

    @Test
    fun norwegianAndPersianFiltersAndCustomAnalyzer() {
        val tokens = WhitespaceAnalyzer.tokenize("f", "blåbærsyltetøj blåbärsyltetöj blaabaersyltetoej baot book")
        val normalized = NorwegianNormalizationFilter.filter(tokens).map { it.term }
        assertEquals(listOf("blåbærsyltetøj", "blåbærsyltetøj", "blåbærsyltetøj", "baot", "book"), normalized)

        val customNo = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("norwegiannormalization")
            .build()
        assertEquals(listOf("blåbærsyltetøj"), customNo.tokenize("f", "blaabaersyltetoej").map { it.term })

        val persianRaw = "می\u200Cخواهم"
        val filtered = PersianCharFilter.filter(persianRaw)
        assertEquals("می خواهم", filtered.text)
        assertEquals(3, filtered.correctOffset(3))

        val customFa = CustomAnalyzer.builder()
            .addCharFilter("persian")
            .withTokenizer("whitespace")
            .build()
        assertEquals(listOf("می", "خواهم"), customFa.tokenize("f", persianRaw).map { it.term })
    }
}
