package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.hunspell.Dictionary as LuceneHunspellDictionary
import org.apache.lucene.analysis.hunspell.HunspellStemFilter as LuceneHunspellStemFilter
import org.apache.lucene.analysis.miscellaneous.SetKeywordMarkerFilter as LuceneSetKeywordMarkerFilter
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.store.ByteBuffersDirectory
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneHunspellParityTest {

    private fun drainTermsAndPos(ts: TokenStream): List<Pair<String, Int>> {
        val termAtt = ts.addAttribute(CharTermAttribute::class.java)
        val posIncAtt = ts.addAttribute(PositionIncrementAttribute::class.java)
        val out = ArrayList<Pair<String, Int>>()
        ts.reset()
        var pos = -1
        while (ts.incrementToken()) {
            pos += posIncAtt.positionIncrement
            out.add(termAtt.toString() to pos)
        }
        ts.end()
        ts.close()
        return out
    }

    private fun buildLuceneDict(
        aff: String,
        dic: String,
        ignoreCase: Boolean = false,
    ): LuceneHunspellDictionary = ByteBuffersDirectory().use { tmp ->
        LuceneHunspellDictionary(
            tmp,
            "hunspell",
            ByteArrayInputStream(aff.encodeToByteArray()),
            listOf(ByteArrayInputStream(dic.encodeToByteArray())),
            ignoreCase,
        )
    }

    @Test
    fun hunspellStemmerAndFilterMatchLucene106OnAffixCombinations() {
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

            SFX G Y 2
            SFX G 0 ing [^e]
            SFX G e ing e

            SFX D Y 1
            SFX D 0 ly/G .

            PFX P Y 1
            PFX P 0 ge/CX .

            SFX Q Y 1
            SFX Q 0 t/C .
        """.trimIndent()

        val dic = """
            7
            happy/UD
            box/S
            walk/SG
            move/G
            run/G	st:run
            work/PQX
            secret/Z
        """.trimIndent()

        for (ignoreCase in listOf(false, true)) {
            val lDict = buildLuceneDict(aff, dic, ignoreCase)
            val kDict = HunspellDictionary.fromStrings(aff, dic, ignoreCase)

            val inputText = "walks Walks WALKS boxes unhappy unhappily walking moving running geworkt work secret unknown"
            for (dedup in listOf(false, true)) {
                for (longestOnly in listOf(false, true)) {
                    val lSrc = LuceneWhitespaceTokenizer().apply { setReader(inputText.reader()) }
                    val lStream = LuceneHunspellStemFilter(lSrc, lDict, dedup, longestOnly)
                    val kOut = HunspellStemFilter(kDict, dedup, longestOnly).filter(
                        WhitespaceAnalyzer.tokenize("f", inputText),
                    )
                    assertEquals(
                        drainTermsAndPos(lStream),
                        kOut.map { it.term to it.position },
                        "ignoreCase=$ignoreCase dedup=$dedup longestOnly=$longestOnly",
                    )
                }
            }
        }
    }

    @Test
    fun hunspellFlagsAliasesIconvOconvAndKeywordsMatchLucene106() {
        val longAff = """
            SET UTF-8
            FLAG long
            IGNORE '
            ICONV 1
            ICONV ph f
            OCONV 1
            OCONV f ph

            SFX ED Y 1
            SFX ED 0 ed .
        """.trimIndent()
        val longDic = """
            2
            fone/ED	st:fone
            keep/ED
        """.trimIndent()

        val lLongDict = buildLuceneDict(longAff, longDic, ignoreCase = true)
        val kLongDict = HunspellDictionary.fromStrings(longAff, longDic, ignoreCase = true)

        val text = "ph'oned keeped"
        val lLongSrc = LuceneWhitespaceTokenizer().apply { setReader(text.reader()) }
        val lLongStream = LuceneHunspellStemFilter(
            LuceneSetKeywordMarkerFilter(lLongSrc, CharArraySet(setOf("keeped"), false)),
            lLongDict,
            true,
            false,
        )
        val kLongOut = HunspellStemFilter(kLongDict, true, false).filterAttributed(
            SetKeywordMarkerFilter(setOf("keeped")).filter(
                WhitespaceAnalyzer.tokenize("f", text).map { it.toAttributed() },
            ),
        )
        assertEquals(
            drainTermsAndPos(lLongStream),
            kLongOut.map { it.token.term to it.token.position },
        )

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

        val lNumDict = buildLuceneDict(numAff, numDic)
        val kNumDict = HunspellDictionary.fromStrings(numAff, numDic)
        val numText = "play plays playing"
        val lNumStream = LuceneHunspellStemFilter(
            LuceneWhitespaceTokenizer().apply { setReader(numText.reader()) },
            lNumDict,
        )
        val kNumOut = HunspellStemFilter(kNumDict).filter(WhitespaceAnalyzer.tokenize("f", numText))
        assertEquals(
            drainTermsAndPos(lNumStream),
            kNumOut.map { it.term to it.position },
        )
    }
}
