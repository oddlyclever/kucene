package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.ar.ArabicAnalyzer as LuceneArabicAnalyzer
import org.apache.lucene.analysis.core.DecimalDigitFilter as LuceneDecimalDigitFilter
import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.cz.CzechAnalyzer as LuceneCzechAnalyzer
import org.apache.lucene.analysis.da.DanishAnalyzer as LuceneDanishAnalyzer
import org.apache.lucene.analysis.el.GreekAnalyzer as LuceneGreekAnalyzer
import org.apache.lucene.analysis.fi.FinnishAnalyzer as LuceneFinnishAnalyzer
import org.apache.lucene.analysis.hu.HungarianAnalyzer as LuceneHungarianAnalyzer
import org.apache.lucene.analysis.no.NorwegianAnalyzer as LuceneNorwegianAnalyzer
import org.apache.lucene.analysis.sv.SwedishAnalyzer as LuceneSwedishAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneNordicEasternArabicCompatibilityTest {
    @Test
    fun decimalDigitFilterMatchesLucene106() {
        val luceneDigitAnalyzer = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = WhitespaceTokenizer()
                return TokenStreamComponents(src, LuceneDecimalDigitFilter(src))
            }
        }
        val kuceneDigitAnalyzer = AnalyzerChain(WhitespaceAnalyzer, DecimalDigitFilter)
        val samples = listOf(
            "0123456789 ٠١٢٣٤٥٦٧٨٩ ۰۱۲۳۴۵۶۷۸۹",
            "०१२३४५६७८९ ０１２３４５６７８９ 𝟎𝟏𝟐𝟑𝟒𝟓𝟔𝟕𝟖𝟗",
            "abc٠١def 𝟙𝟚𝟛-𝟟𝟠𝟡 𞥐𞥑𞥙",
            "",
        )
        luceneDigitAnalyzer.use { lDigits ->
            assertMatchesAll(lDigits, kuceneDigitAnalyzer, samples, "DecimalDigitFilter")
        }
    }

    @Test
    fun nordicAndHungarianAnalyzersMatchLucene106() {
        val svSamples = listOf(
            "De stora husen och de svenska träden i skogen",
            "böckerna lästes snabbt av studenterna i Stockholm",
            "kärlekens vänskaplighet och fullständiga lösningar",
            "",
        )
        LuceneSwedishAnalyzer().use { lSv ->
            assertMatchesAll(lSv, SwedishAnalyzer(), svSamples, "SwedishAnalyzer")
        }
        LuceneSwedishAnalyzer(LuceneSwedishAnalyzer.getDefaultStopSet(), CharArraySet(listOf("husen"), false)).use { lSvExcl ->
            assertMatchesAll(lSvExcl, SwedishAnalyzer(stemExclusions = setOf("husen")), svSamples, "SwedishAnalyzer(excl)")
        }

        val noSamples = listOf(
            "De store husene og de norske fjellene i nord",
            "kjærligheten bøkene skriveren skrev brev på kontoret",
            "tryggheten lovlighetens hemmeligheter",
            "",
        )
        LuceneNorwegianAnalyzer().use { lNo ->
            assertMatchesAll(lNo, NorwegianAnalyzer(), noSamples, "NorwegianAnalyzer")
        }
        LuceneNorwegianAnalyzer(LuceneNorwegianAnalyzer.getDefaultStopSet(), CharArraySet(listOf("husene"), false)).use { lNoExcl ->
            assertMatchesAll(lNoExcl, NorwegianAnalyzer(stemExclusions = setOf("husene")), noSamples, "NorwegianAnalyzer(excl)")
        }

        val daSamples = listOf(
            "De store huse og de danske øer i havet",
            "kærligheden bøgerne læreren skrev hurtigt og hjælpsomt",
            "mulighedernes grænseløst arbejde",
            "",
        )
        LuceneDanishAnalyzer().use { lDa ->
            assertMatchesAll(lDa, DanishAnalyzer(), daSamples, "DanishAnalyzer")
        }
        LuceneDanishAnalyzer(LuceneDanishAnalyzer.getDefaultStopSet(), CharArraySet(listOf("danske"), false)).use { lDaExcl ->
            assertMatchesAll(lDaExcl, DanishAnalyzer(stemExclusions = setOf("danske")), daSamples, "DanishAnalyzer(excl)")
        }

        val fiSamples = listOf(
            "Suuret talot ja kauniit puut metsässä",
            "autojen taloissa koirien kissojen maiden puiden teiden",
            "kauneudenhyveet kirjoituksissamme opiskelijoillekin",
            "yhdistyksessä kauniisti nopeammin parempia",
            "",
        )
        LuceneFinnishAnalyzer().use { lFi ->
            assertMatchesAll(lFi, FinnishAnalyzer(), fiSamples, "FinnishAnalyzer")
        }
        LuceneFinnishAnalyzer(LuceneFinnishAnalyzer.getDefaultStopSet(), CharArraySet(listOf("taloissa"), false)).use { lFiExcl ->
            assertMatchesAll(lFiExcl, FinnishAnalyzer(stemExclusions = setOf("taloissa")), fiSamples, "FinnishAnalyzer(excl)")
        }

        val huSamples = listOf(
            "A magyar könyvek és a nagy házak a városban",
            "embereknek barátainkkal asztalokon kerekekből",
            "gyönyörűséggel tanulóinkért szabadságáról",
            "",
        )
        LuceneHungarianAnalyzer().use { lHu ->
            assertMatchesAll(lHu, HungarianAnalyzer(), huSamples, "HungarianAnalyzer")
        }
        LuceneHungarianAnalyzer(LuceneHungarianAnalyzer.getDefaultStopSet(), CharArraySet(listOf("házak"), false)).use { lHuExcl ->
            assertMatchesAll(lHuExcl, HungarianAnalyzer(stemExclusions = setOf("házak")), huSamples, "HungarianAnalyzer(excl)")
        }
    }

    @Test
    fun czechGreekAndArabicAnalyzersMatchLucene106() {
        val czSamples = listOf(
            "Krásné české město a staré knihy o historii",
            "učitelé studentům napsali dopisy o zkouškách",
            "pánův hrad, přítelův dům, městečko, čeština",
            "",
        )
        LuceneCzechAnalyzer().use { lCz ->
            assertMatchesAll(lCz, CzechAnalyzer(), czSamples, "CzechAnalyzer")
        }
        LuceneCzechAnalyzer(LuceneCzechAnalyzer.getDefaultStopSet(), CharArraySet(listOf("knihy"), false)).use { lCzExcl ->
            assertMatchesAll(lCzExcl, CzechAnalyzer(stemExclusions = setOf("knihy")), czSamples, "CzechAnalyzer(excl)")
        }

        val elSamples = listOf(
            "Ο μέγας κόσμος και οι πόλεις της Ελλάδας",
            "ΆΈΉΊΌΎΏ ΪΫ ΐΰ άέήίόύώ ς σ",
            "καθεστώτος γεγονότων φωτός πατέρας ελπίδες βελτιώνονται",
            "οπωσδήποτε μεγαλύτερος μικρότερη ανώτατος",
            "",
        )
        LuceneGreekAnalyzer().use { lEl ->
            assertMatchesAll(lEl, GreekAnalyzer(), elSamples, "GreekAnalyzer")
        }

        val arSamples = listOf(
            "الْمَكْتَبَةُ الكَبيرَةُ في القَاهِرَةِ ١٢٣٤٥",
            "والكتابات والمكتبات بالمدرسة للطلاب كالنجوم فالمستقبل",
            "إسلام أحمد آمن على يكتبون كتابة جميـلة",
            "من وفي إلى على هذه الذي كانت",
            "",
        )
        LuceneArabicAnalyzer().use { lAr ->
            assertMatchesAll(lAr, ArabicAnalyzer(), arSamples, "ArabicAnalyzer")
        }
        LuceneArabicAnalyzer(LuceneArabicAnalyzer.getDefaultStopSet(), CharArraySet(listOf("القاهره"), false)).use { lArExcl ->
            assertMatchesAll(lArExcl, ArabicAnalyzer(stemExclusions = setOf("القاهره")), arSamples, "ArabicAnalyzer(excl)")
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
