package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemainingLanguagesTest {
    @Test
    fun brazilianTurkishAndBasqueAnalyzers() {
        val brTokens = BrazilianAnalyzer().tokenize(
            "body",
            "Os computadores brasileiros realizam cálculos complexos e comparações",
        )
        assertTrue(brTokens.none { it.term == "os" || it.term == "e" })
        assertTrue(brTokens.any { it.term == "comput" })
        assertEquals(
            listOf("computadores"),
            BrazilianAnalyzer(stemExclusions = setOf("computadores"))
                .tokenize("body", "computadores")
                .map { it.term },
        )

        val trTokens = TurkishAnalyzer().tokenize(
            "body",
            "İstanbul'da kitaplar ve öğrenciler IŞIK I\u0307STANBUL okullarda",
        )
        assertTrue(trTokens.none { it.term == "ve" })
        assertTrue(trTokens.any { it.term.startsWith("istanbul") })
        assertTrue(trTokens.any { it.term == "ışık" })
        assertEquals(
            listOf("istanbul"),
            TurkishLowerCaseFilter.filter(
                ApostropheFilter.filter(Uax29StandardTokenizer.tokenize("body", "I\u0307stanbul'dan")),
            ).map { it.term },
        )

        val euTokens = BasqueAnalyzer().tokenize(
            "body",
            "Euskal herriko mendiak eta ibaiak oso ederrak dira",
        )
        assertTrue(euTokens.none { it.term == "eta" || it.term == "dira" })
        assertEquals(
            listOf("mendiak"),
            BasqueAnalyzer(stemExclusions = setOf("mendiak")).tokenize("body", "mendiak").map { it.term },
        )
    }

    @Test
    fun armenianLithuanianEstonianAndGalicianAnalyzers() {
        val hyTokens = ArmenianAnalyzer().tokenize(
            "body",
            "Հայաստանի գեղեցիկ լեռները և գետերը շատ հին են",
        )
        assertTrue(hyTokens.none { it.term == "և" || it.term == "են" })
        assertTrue(hyTokens.isNotEmpty())

        val ltTokens = LithuanianAnalyzer().tokenize(
            "body",
            "Lietuvos gražūs miestai ir dideli miškai su upėmis",
        )
        assertTrue(ltTokens.none { it.term == "ir" || it.term == "su" })
        assertEquals(
            listOf("miestai"),
            LithuanianAnalyzer(stemExclusions = setOf("miestai"))
                .tokenize("body", "miestai")
                .map { it.term },
        )

        val etTokens = EstonianAnalyzer().tokenize(
            "body",
            "Eesti ilusad metsad ja järved ning jõed põhjas",
        )
        assertTrue(etTokens.none { it.term == "ja" || it.term == "ning" })
        assertTrue(etTokens.isNotEmpty())

        val glTokens = GalicianAnalyzer().tokenize(
            "body",
            "As cidades galegas teñen fermosas praias e camións grandes",
        )
        assertTrue(glTokens.none { it.term == "as" || it.term == "e" || it.term == "camións" })
        assertTrue(glTokens.any { it.term == "cid" })

        val glMin = GalicianMinimalStemFilter().filter(
            Uax29StandardTokenizer.tokenize("body", "camións"),
        )
        assertEquals(listOf("camión"), glMin.map { it.term })
    }

    @Test
    fun bengaliSerbianTamilTeluguNepaliAndSoraniAnalyzers() {
        val bnTokens = BengaliAnalyzer().tokenize(
            "body",
            "১২৩ বাংলাদেশের সুন্দর নদী ও বইগুলো পড়ছি",
        )
        assertTrue(bnTokens.none { it.term == "ও" })
        assertTrue(bnTokens.any { it.term == "123" })
        assertEquals(
            listOf("বইগুলো"),
            BengaliAnalyzer(stemExclusions = setOf("বইগুলো")).tokenize("body", "বইগুলো").map { it.term },
        )

        val srTokens = SerbianAnalyzer().tokenize(
            "body",
            "Београдски људи читају књиге и ђак учи",
        )
        assertTrue(srTokens.none { it.term == "и" })
        assertTrue(srTokens.all { chIsAsciiOrDigit(it.term) })
        assertEquals(
            listOf("ljud", "džak"),
            SerbianNormalizationRegularFilter.filter(
                LowerCaseFilter.filter(Uax29StandardTokenizer.tokenize("body", "Људ Џак")),
            ).map { it.term },
        )

        val taTokens = TamilAnalyzer().tokenize(
            "body",
            "தமிழ் மொழியின் அழகான பாடல்கள் மற்றும் புத்தகங்கள் ௧௨",
        )
        assertTrue(taTokens.none { it.term == "மற்றும்" })
        assertTrue(taTokens.isNotEmpty())

        val teTokens = TeluguAnalyzer().tokenize(
            "body",
            "౧౨౩ తెలుగు భాషలో అందమైన పుస్తకాలు మరియు కథలు ఉన్నాయి",
        )
        assertTrue(teTokens.none { it.term == "మరియు" || it.term == "ఉన్నాయి" })
        assertTrue(teTokens.any { it.term == "123" })

        val neTokens = NepaliAnalyzer().tokenize(
            "body",
            "१२३ नेपालको सुन्दर हिमाल र नदीहरू राम्रा छन्",
        )
        assertTrue(neTokens.none { it.term == "र" || it.term == "छन्" })
        assertTrue(neTokens.any { it.term == "123" })

        val ckbTokens = SoraniAnalyzer().tokenize(
            "body",
            "كتێبەكان و قوتابخانە گەورەكان لە كوردستان ١٢٣",
        )
        assertTrue(ckbTokens.none { it.term == "و" || it.term == "لە" })
        assertTrue(ckbTokens.any { it.term == "123" })
        assertFalse(SoraniNormalizationFilter.normalize("كي").contains('\u0643'))
    }

    @Test
    fun emptyInputProducesEmptyTokensAcrossAllAnalyzers() {
        val analyzers = listOf(
            BrazilianAnalyzer(),
            TurkishAnalyzer(),
            BasqueAnalyzer(),
            ArmenianAnalyzer(),
            LithuanianAnalyzer(),
            EstonianAnalyzer(),
            GalicianAnalyzer(),
            BengaliAnalyzer(),
            SerbianAnalyzer(),
            TamilAnalyzer(),
            TeluguAnalyzer(),
            NepaliAnalyzer(),
            SoraniAnalyzer(),
        )
        for (analyzer in analyzers) {
            assertEquals(emptyList(), analyzer.tokenize("body", ""))
            assertEquals(emptyList(), analyzer.tokenize("body", "   "))
        }
    }

    private fun chIsAsciiOrDigit(s: String): Boolean = s.all { it.code < 128 }
}
