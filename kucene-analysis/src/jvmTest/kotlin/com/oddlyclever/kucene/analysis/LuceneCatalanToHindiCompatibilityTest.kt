package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.bg.BulgarianAnalyzer as LuceneBulgarianAnalyzer
import org.apache.lucene.analysis.ca.CatalanAnalyzer as LuceneCatalanAnalyzer
import org.apache.lucene.analysis.fa.PersianAnalyzer as LucenePersianAnalyzer
import org.apache.lucene.analysis.ga.IrishAnalyzer as LuceneIrishAnalyzer
import org.apache.lucene.analysis.hi.HindiAnalyzer as LuceneHindiAnalyzer
import org.apache.lucene.analysis.id.IndonesianAnalyzer as LuceneIndonesianAnalyzer
import org.apache.lucene.analysis.lv.LatvianAnalyzer as LuceneLatvianAnalyzer
import org.apache.lucene.analysis.ro.RomanianAnalyzer as LuceneRomanianAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneCatalanToHindiCompatibilityTest {
    @Test
    fun catalanIrishAndRomanianAnalyzersMatchLucene106() {
        val caSamples = listOf(
            "L'arbre de la ciutat i els llibres grans d'aigua",
            "Els estudiants treballaven intensament en l'universitat",
            "col·laboració i ciències aplicades per l'empresa",
            "",
        )
        LuceneCatalanAnalyzer().use { lCa ->
            assertMatchesAll(lCa, CatalanAnalyzer(), caSamples, "CatalanAnalyzer")
        }
        LuceneCatalanAnalyzer(LuceneCatalanAnalyzer.getDefaultStopSet(), CharArraySet(listOf("llibres"), false)).use { lCaExcl ->
            assertMatchesAll(lCaExcl, CatalanAnalyzer(stemExclusions = setOf("llibres")), caSamples, "CatalanAnalyzer(excl)")
        }

        val gaSamples = listOf(
            "d'fhág an t-athair agus m'athair sa bhaile",
            "nAthair tAthair h-éireann b'fhearr agus ár gcuid oibre",
            "ceannacht scoileanna Éireannacha le h-aoibhneas",
            "",
        )
        LuceneIrishAnalyzer().use { lGa ->
            assertMatchesAll(lGa, IrishAnalyzer(), gaSamples, "IrishAnalyzer")
        }
        LuceneIrishAnalyzer(LuceneIrishAnalyzer.getDefaultStopSet(), CharArraySet(listOf("athair"), false)).use { lGaExcl ->
            assertMatchesAll(lGaExcl, IrishAnalyzer(stemExclusions = setOf("athair")), gaSamples, "IrishAnalyzer(excl)")
        }

        val roSamples = listOf(
            "Şcoala românească şi ţara frumoasă din pădure",
            "Școala românească și țara frumoasă cu studenții",
            "lucrările științifice despre istoria veche",
            "",
        )
        LuceneRomanianAnalyzer().use { lRo ->
            assertMatchesAll(lRo, RomanianAnalyzer(), roSamples, "RomanianAnalyzer")
        }
        LuceneRomanianAnalyzer(LuceneRomanianAnalyzer.getDefaultStopSet(), CharArraySet(listOf("școală"), false)).use { lRoExcl ->
            assertMatchesAll(lRoExcl, RomanianAnalyzer(stemExclusions = setOf("școală")), roSamples, "RomanianAnalyzer(excl)")
        }
    }

    @Test
    fun bulgarianLatvianAndIndonesianAnalyzersMatchLucene106() {
        val bgSamples = listOf(
            "Книгите и училищата в големия град на България",
            "студентите четат нови разкази и пишат писма",
            "пътища приятели ветрове градове",
            "",
        )
        LuceneBulgarianAnalyzer().use { lBg ->
            assertMatchesAll(lBg, BulgarianAnalyzer(), bgSamples, "BulgarianAnalyzer")
        }
        LuceneBulgarianAnalyzer(LuceneBulgarianAnalyzer.getDefaultStopSet(), CharArraySet(listOf("книгите"), false)).use { lBgExcl ->
            assertMatchesAll(lBgExcl, BulgarianAnalyzer(stemExclusions = setOf("книгите")), bgSamples, "BulgarianAnalyzer(excl)")
        }

        val lvSamples = listOf(
            "Latvijas skaistās pilsētas un vecās grāmatas",
            "skolēniem draugiem mežos ceļos un upēs",
            "kšņām kšuļi brīnišķīgiem cilvēkiem",
            "",
        )
        LuceneLatvianAnalyzer().use { lLv ->
            assertMatchesAll(lLv, LatvianAnalyzer(), lvSamples, "LatvianAnalyzer")
        }
        LuceneLatvianAnalyzer(LuceneLatvianAnalyzer.getDefaultStopSet(), CharArraySet(listOf("grāmatas"), false)).use { lLvExcl ->
            assertMatchesAll(lLvExcl, LatvianAnalyzer(stemExclusions = setOf("grāmatas")), lvSamples, "LatvianAnalyzer(excl)")
        }

        val idSamples = listOf(
            "Saya belajar membaca buku dan menulis cerita indah",
            "pemerintahan menyapu menari penulisan berkemah perumahan",
            "rumahku bukumu rumahnya apakah ini makanan",
            "",
        )
        LuceneIndonesianAnalyzer().use { lId ->
            assertMatchesAll(lId, IndonesianAnalyzer(), idSamples, "IndonesianAnalyzer")
        }
        LuceneIndonesianAnalyzer(LuceneIndonesianAnalyzer.getDefaultStopSet(), CharArraySet(listOf("belajar"), false)).use { lIdExcl ->
            assertMatchesAll(lIdExcl, IndonesianAnalyzer(stemExclusions = setOf("belajar")), idSamples, "IndonesianAnalyzer(excl)")
        }
    }

    @Test
    fun persianAndHindiAnalyzersMatchLucene106() {
        val faSamples = listOf(
            "می‌خواهم کتاب‌ها و نامه‌های زیبا بنویسم ۱۲۳",
            "دانشگاه تهران و دانشجویان پژوهشگر ایران",
            "در خانهٔ بزرگ کنار درختان سبز با ۱۲۳۴",
            "",
        )
        LucenePersianAnalyzer().use { lFa ->
            assertMatchesAll(lFa, PersianAnalyzer(), faSamples, "PersianAnalyzer")
        }
        LucenePersianAnalyzer(LucenePersianAnalyzer.getDefaultStopSet(), CharArraySet(listOf("كتابها"), false)).use { lFaExcl ->
            assertMatchesAll(lFaExcl, PersianAnalyzer(stemExclusions = setOf("كتابها")), faSamples, "PersianAnalyzer(excl)")
        }

        val hiSamples = listOf(
            "१२३ किताबें और विद्यालय में छात्र पढ़ते हैं",
            "क़लम ख़बर ग़ज़ल ज़मीन सड़कें पत्तियाँ",
            "हिन्दी भाषा के सुंदर साहित्य और कविताएँ",
            "",
        )
        LuceneHindiAnalyzer().use { lHi ->
            assertMatchesAll(lHi, HindiAnalyzer(), hiSamples, "HindiAnalyzer")
        }
        LuceneHindiAnalyzer(LuceneHindiAnalyzer.getDefaultStopSet(), CharArraySet(listOf("किताबें"), false)).use { lHiExcl ->
            assertMatchesAll(lHiExcl, HindiAnalyzer(stemExclusions = setOf("किताबें")), hiSamples, "HindiAnalyzer(excl)")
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
