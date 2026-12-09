package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HunspellTest {

    @Test
    fun stemmerSupportsPrefixSuffixCrossProductConditionsAndContinuations() {
        val aff = """
            SET UTF-8
            NEEDAFFIX X
            CIRCUMFIX C
            ONLYINCOMPOUND Z

            PFX U Y 1
            PFX U 0 un .

            SFX S Y 2
            SFX S 0 s [^sxz]
            SFX S 0 es [sx]

            SFX G Y 1
            SFX G 0 ing .

            SFX D Y 1
            SFX D y ily/G y

            PFX P Y 1
            PFX P 0 ge/CX .

            SFX Q Y 1
            SFX Q 0 t/C .
        """.trimIndent()

        val dic = """
            6
            happy/UD
            box/S
            walk/SG
            run/G	st:run
            work/PQX
            secret/Z
        """.trimIndent()

        val dict = HunspellDictionary.fromStrings(aff, dic)
        val stemmer = HunspellStemmer(dict)

        assertEquals(listOf("box"), stemmer.stem("boxes"))
        assertEquals(listOf("walk"), stemmer.stem("walks"))
        assertEquals(listOf("walk"), stemmer.stem("walking"))
        assertEquals(listOf("happy"), stemmer.stem("unhappy"))
        assertEquals(listOf("happy"), stemmer.stem("unhappily"))
        assertEquals(listOf("happy"), stemmer.stem("happilying"))
        assertEquals(listOf("walk"), stemmer.stem("Walks"))
        assertEquals(listOf("walk"), stemmer.stem("WALKS"))
        assertEquals(listOf("run"), stemmer.stem("runing"))

        // NEEDAFFIX + CIRCUMFIX: "geworkt" resolves to "work", whereas "gework" and "workt" alone do not.
        assertEquals(listOf("work"), stemmer.stem("geworkt"))
        assertTrue(stemmer.stem("work").isEmpty())
        assertTrue(stemmer.stem("gework").isEmpty())

        // ONLYINCOMPOUND entries are skipped outside compound context.
        assertTrue(stemmer.stem("secret").isEmpty())
    }

    @Test
    fun flagModesAliasesIconvOconvIgnoreAndFilterOptionsWork() {
        val longAff = """
            SET UTF-8
            FLAG long
            IGNORE '
            ICONV 1
            ICONV ph f
            OCONV 1
            OCONV f ph

            SFX ED Y 1
            SFX ED 0 d e
        """.trimIndent()
        val longDic = """
            1
            fone/ED	st:fone
        """.trimIndent()
        val longDict = HunspellDictionary.fromStrings(longAff, longDic, ignoreCase = true)
        assertEquals(listOf("phone"), HunspellStemmer(longDict).stem("ph'oned"))

        val numAff = """
            SET UTF-8
            FLAG num
            AF 1
            AF 10,20
            SFX 10 Y 1
            SFX 10 0 s .
            SFX 20 Y 1
            SFX 20 0 ing .
        """.trimIndent()
        val numDic = """
            1
            play/1
        """.trimIndent()
        val numDict = HunspellDictionary.fromStrings(numAff, numDic)
        assertEquals(listOf("play"), HunspellStemmer(numDict).stem("plays"))
        assertEquals(listOf("play"), HunspellStemmer(numDict).stem("playing"))

        // HunspellStemFilter with dedup, longestOnly, and keyword protection.
        val multiAff = """
            SFX A Y 1
            SFX A 0 s .
            SFX B Y 1
            SFX B 0 s .
        """.trimIndent()
        val multiDic = """
            3
            cat/A
            cat/B
            cats
        """.trimIndent()
        val multiDict = HunspellDictionary.fromStrings(multiAff, multiDic)
        val tokens = listOf(Token("cats", 0, 0, 4))

        assertEquals(listOf("cats", "cat", "cat"), HunspellStemFilter(multiDict, dedup = false).filter(tokens).map { it.term })
        assertEquals(listOf("cats", "cat"), HunspellStemFilter(multiDict, dedup = true).filter(tokens).map { it.term })
        assertEquals(listOf("cats"), HunspellStemFilter(multiDict, longestOnly = true).filter(tokens).map { it.term })

        val kwProtected = listOf(
            AttributedToken(Token("cats", 0, 0, 4), keyword = true),
            AttributedToken(Token("cats", 1, 5, 9), keyword = false),
        )
        val filteredAttr = HunspellStemFilter(multiDict, dedup = true).filterAttributed(kwProtected)
        assertEquals(listOf("cats", "cats", "cat"), filteredAttr.map { it.token.term })
        assertEquals(listOf(0, 1, 1), filteredAttr.map { it.token.position })
    }
}
