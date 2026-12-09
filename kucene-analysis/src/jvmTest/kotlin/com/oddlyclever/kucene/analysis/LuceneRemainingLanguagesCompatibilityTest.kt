package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.Tokenizer
import org.apache.lucene.analysis.bn.BengaliAnalyzer as LuceneBengaliAnalyzer
import org.apache.lucene.analysis.br.BrazilianAnalyzer as LuceneBrazilianAnalyzer
import org.apache.lucene.analysis.ckb.SoraniAnalyzer as LuceneSoraniAnalyzer
import org.apache.lucene.analysis.core.LowerCaseFilter as LuceneLowerCaseFilter
import org.apache.lucene.analysis.et.EstonianAnalyzer as LuceneEstonianAnalyzer
import org.apache.lucene.analysis.eu.BasqueAnalyzer as LuceneBasqueAnalyzer
import org.apache.lucene.analysis.gl.GalicianAnalyzer as LuceneGalicianAnalyzer
import org.apache.lucene.analysis.gl.GalicianMinimalStemFilter as LuceneGalicianMinimalStemFilter
import org.apache.lucene.analysis.hy.ArmenianAnalyzer as LuceneArmenianAnalyzer
import org.apache.lucene.analysis.lt.LithuanianAnalyzer as LuceneLithuanianAnalyzer
import org.apache.lucene.analysis.ne.NepaliAnalyzer as LuceneNepaliAnalyzer
import org.apache.lucene.analysis.sr.SerbianAnalyzer as LuceneSerbianAnalyzer
import org.apache.lucene.analysis.sr.SerbianNormalizationRegularFilter as LuceneSerbianNormalizationRegularFilter
import org.apache.lucene.analysis.standard.StandardTokenizer as LuceneStandardTokenizer
import org.apache.lucene.analysis.ta.TamilAnalyzer as LuceneTamilAnalyzer
import org.apache.lucene.analysis.te.TeluguAnalyzer as LuceneTeluguAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tr.ApostropheFilter as LuceneApostropheFilter
import org.apache.lucene.analysis.tr.TurkishAnalyzer as LuceneTurkishAnalyzer
import org.apache.lucene.analysis.tr.TurkishLowerCaseFilter as LuceneTurkishLowerCaseFilter
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneRemainingLanguagesCompatibilityTest {
    @Test
    fun stopWordSetsMatchLucene106() {
        assertStopSetMatches(LuceneBrazilianAnalyzer.getDefaultStopSet(), BrazilianStopWords, "Brazilian")
        assertStopSetMatches(LuceneTurkishAnalyzer.getDefaultStopSet(), TurkishStopWords, "Turkish")
        assertStopSetMatches(LuceneBasqueAnalyzer.getDefaultStopSet(), BasqueStopWords, "Basque")
        assertStopSetMatches(LuceneArmenianAnalyzer.getDefaultStopSet(), ArmenianStopWords, "Armenian")
        assertStopSetMatches(LuceneLithuanianAnalyzer.getDefaultStopSet(), LithuanianStopWords, "Lithuanian")
        assertStopSetMatches(LuceneEstonianAnalyzer.getDefaultStopSet(), EstonianStopWords, "Estonian")
        assertStopSetMatches(LuceneGalicianAnalyzer.getDefaultStopSet(), GalicianStopWords, "Galician")
        assertStopSetMatches(LuceneBengaliAnalyzer.getDefaultStopSet(), BengaliStopWords, "Bengali")
        assertStopSetMatches(LuceneSerbianAnalyzer.getDefaultStopSet(), SerbianStopWords, "Serbian")
        assertStopSetMatches(LuceneTamilAnalyzer.getDefaultStopSet(), TamilStopWords, "Tamil")
        assertStopSetMatches(LuceneTeluguAnalyzer.getDefaultStopSet(), TeluguStopWords, "Telugu")
        assertStopSetMatches(LuceneNepaliAnalyzer.getDefaultStopSet(), NepaliStopWords, "Nepali")
        assertStopSetMatches(LuceneSoraniAnalyzer.getDefaultStopSet(), SoraniStopWords, "Sorani")
    }

    @Test
    fun brazilianTurkishBasqueAndArmenianMatchLucene106() {
        val brSamples = listOf(
            "Os computadores brasileiros realizam cálculos complexos e comparações",
            "tecnologia biologia astronomia rapidamente universidades ações nação",
            "falávamos comeriam partiriam caminharam falando bebendo partindo",
            "ab -12 \"teste!\" a b x",
            "",
        )
        LuceneBrazilianAnalyzer().use { lBr ->
            assertMatchesAll(lBr, BrazilianAnalyzer(), brSamples, "BrazilianAnalyzer")
        }
        LuceneBrazilianAnalyzer(
            LuceneBrazilianAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("computadores"), false),
        ).use { lBrExcl ->
            assertMatchesAll(lBrExcl, BrazilianAnalyzer(stemExclusions = setOf("computadores")), brSamples, "BrazilianAnalyzer(excl)")
        }

        val trSamples = listOf(
            "İstanbul'da kitaplar ve öğrenciler güneşli günlerde okullara gitti",
            "IŞIK I\u0307STANBUL I\u0301\u0307stanbul Türkiye’nin başkentinde çalışıyoruz",
            "evlerimizden geleceğimizdeki kitaplardan ağaçların 2025'te",
            "",
        )
        LuceneTurkishAnalyzer().use { lTr ->
            assertMatchesAll(lTr, TurkishAnalyzer(), trSamples, "TurkishAnalyzer")
        }
        LuceneTurkishAnalyzer(
            LuceneTurkishAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("kitaplar"), false),
        ).use { lTrExcl ->
            assertMatchesAll(lTrExcl, TurkishAnalyzer(stemExclusions = setOf("kitaplar")), trSamples, "TurkishAnalyzer(excl)")
        }

        val trChainAnalyzer = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src: Tokenizer = LuceneStandardTokenizer()
                val res: TokenStream = LuceneTurkishLowerCaseFilter(LuceneApostropheFilter(src))
                return TokenStreamComponents(src, res)
            }
        }
        trChainAnalyzer.use { lTrFilters ->
            assertMatchesAll(
                lTrFilters,
                AnalyzerChain(Uax29StandardTokenizer, ApostropheFilter, TurkishLowerCaseFilter),
                trSamples,
                "Apostrophe+TurkishLowerCaseFilter",
            )
        }

        val euSamples = listOf(
            "Euskal herriko mendiak eta ibaiak oso ederrak dira",
            "etxeetako lagunekin liburutegietan ikasleek irakurtzen dute",
            "herrialdeak mendizaleek bideetan",
            "",
        )
        LuceneBasqueAnalyzer().use { lEu ->
            assertMatchesAll(lEu, BasqueAnalyzer(), euSamples, "BasqueAnalyzer")
        }
        LuceneBasqueAnalyzer(
            LuceneBasqueAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("mendiak"), false),
        ).use { lEuExcl ->
            assertMatchesAll(lEuExcl, BasqueAnalyzer(stemExclusions = setOf("mendiak")), euSamples, "BasqueAnalyzer(excl)")
        }

        val hySamples = listOf(
            "Հայաստանի գեղեցիկ լեռները և գետերը շատ հին են",
            "քաղաքներից ուսանողներով գրքերը տներում կարդում",
            "",
        )
        LuceneArmenianAnalyzer().use { lHy ->
            assertMatchesAll(lHy, ArmenianAnalyzer(), hySamples, "ArmenianAnalyzer")
        }
        LuceneArmenianAnalyzer(
            LuceneArmenianAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("լեռները"), false),
        ).use { lHyExcl ->
            assertMatchesAll(lHyExcl, ArmenianAnalyzer(stemExclusions = setOf("լեռները")), hySamples, "ArmenianAnalyzer(excl)")
        }
    }

    @Test
    fun lithuanianEstonianAndGalicianMatchLucene106() {
        val ltSamples = listOf(
            "Lietuvos gražūs miestai ir dideli miškai su upėmis",
            "studentams knygose mokyklos darbuotojams greičiausiai",
            "geriausius žaliausiomis keliuose",
            "",
        )
        LuceneLithuanianAnalyzer().use { lLt ->
            assertMatchesAll(lLt, LithuanianAnalyzer(), ltSamples, "LithuanianAnalyzer")
        }
        LuceneLithuanianAnalyzer(
            LuceneLithuanianAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("miestai"), false),
        ).use { lLtExcl ->
            assertMatchesAll(lLtExcl, LithuanianAnalyzer(stemExclusions = setOf("miestai")), ltSamples, "LithuanianAnalyzer(excl)")
        }

        val etSamples = listOf(
            "Eesti ilusad metsad ja järved on põhjas",
            "ülikoolide raamatutest sõpradele inimestega kõndisime",
            "suurimate linnadega kaunilt",
            "",
        )
        LuceneEstonianAnalyzer().use { lEt ->
            assertMatchesAll(lEt, EstonianAnalyzer(), etSamples, "EstonianAnalyzer")
        }
        LuceneEstonianAnalyzer(
            LuceneEstonianAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("metsad"), false),
        ).use { lEtExcl ->
            assertMatchesAll(lEtExcl, EstonianAnalyzer(stemExclusions = setOf("metsad")), etSamples, "EstonianAnalyzer(excl)")
        }

        val glSamples = listOf(
            "As cidades galegas teñen fermosas praias e camións grandes",
            "traballadores rapidamente xornais paises papeis felices",
            "espazo cansadísimo mulleres cantábamos",
            "",
        )
        LuceneGalicianAnalyzer().use { lGl ->
            assertMatchesAll(lGl, GalicianAnalyzer(), glSamples, "GalicianAnalyzer")
        }
        LuceneGalicianAnalyzer(
            LuceneGalicianAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("cidades"), false),
        ).use { lGlExcl ->
            assertMatchesAll(lGlExcl, GalicianAnalyzer(stemExclusions = setOf("cidades")), glSamples, "GalicianAnalyzer(excl)")
        }

        val lGlMinimal = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src: Tokenizer = LuceneStandardTokenizer()
                return TokenStreamComponents(src, LuceneGalicianMinimalStemFilter(LuceneLowerCaseFilter(src)))
            }
        }
        lGlMinimal.use { lMin ->
            assertMatchesAll(
                lMin,
                AnalyzerChain(Uax29StandardTokenizer, LowerCaseFilter, GalicianMinimalStemFilter()),
                glSamples,
                "GalicianMinimalStemFilter",
            )
        }
    }

    @Test
    fun bengaliSerbianTamilTeluguNepaliAndSoraniMatchLucene106() {
        val bnSamples = listOf(
            "১২৩ বাংলাদেশের সুন্দর নদী ও বইগুলো পড়ছি",
            "ক্ষমা ব্যথা জ্বর দুঃখ পাখিগুলো আসিয়াছিলাম",
            "",
        )
        LuceneBengaliAnalyzer().use { lBn ->
            assertMatchesAll(lBn, BengaliAnalyzer(), bnSamples, "BengaliAnalyzer")
        }
        LuceneBengaliAnalyzer(
            LuceneBengaliAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("বইগুলো"), false),
        ).use { lBnExcl ->
            assertMatchesAll(lBnExcl, BengaliAnalyzer(stemExclusions = setOf("বইগুলো")), bnSamples, "BengaliAnalyzer(excl)")
        }

        val srSamples = listOf(
            "Београдски људи читају књиге и ђак учи џеп",
            "prelepih gradova učenicima prijateljima šuma đaci čovek",
            "",
        )
        LuceneSerbianAnalyzer().use { lSr ->
            assertMatchesAll(lSr, SerbianAnalyzer(), srSamples, "SerbianAnalyzer")
        }
        LuceneSerbianAnalyzer(
            LuceneSerbianAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("књиге"), false),
        ).use { lSrExcl ->
            assertMatchesAll(lSrExcl, SerbianAnalyzer(stemExclusions = setOf("књиге")), srSamples, "SerbianAnalyzer(excl)")
        }

        val lSrReg = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src: Tokenizer = LuceneStandardTokenizer()
                return TokenStreamComponents(src, LuceneSerbianNormalizationRegularFilter(LuceneLowerCaseFilter(src)))
            }
        }
        lSrReg.use { lReg ->
            assertMatchesAll(
                lReg,
                AnalyzerChain(Uax29StandardTokenizer, LowerCaseFilter, SerbianNormalizationRegularFilter),
                srSamples,
                "SerbianNormalizationRegularFilter",
            )
        }

        val taSamples = listOf(
            "தமிழ் மொழியின் அழகான பாடல்கள் மற்றும் புத்தகங்கள்",
            "மாணவர்கள் பள்ளிகளில் படிக்கிறார்கள் வீடுகளில் ௧௨",
            "",
        )
        LuceneTamilAnalyzer().use { lTa ->
            assertMatchesAll(lTa, TamilAnalyzer(), taSamples, "TamilAnalyzer")
        }
        LuceneTamilAnalyzer(
            LuceneTamilAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("பாடல்கள்"), false),
        ).use { lTaExcl ->
            assertMatchesAll(lTaExcl, TamilAnalyzer(stemExclusions = setOf("பாடல்கள்")), taSamples, "TamilAnalyzer(excl)")
        }

        val teSamples = listOf(
            "౧౨౩ తెలుగు భాషలో అందమైన పుస్తకాలు మరియు కథలు ఉన్నాయి",
            "విద్యార్థులు పాఠశాలలలో చదువుతారు ఊళ్ళు",
            "ABC Telugu",
            "",
        )
        LuceneTeluguAnalyzer().use { lTe ->
            assertMatchesAll(lTe, TeluguAnalyzer(), teSamples, "TeluguAnalyzer")
        }
        LuceneTeluguAnalyzer(
            LuceneTeluguAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("పుస్తకాలు"), false),
        ).use { lTeExcl ->
            assertMatchesAll(lTeExcl, TeluguAnalyzer(stemExclusions = setOf("పుస్తకాలు")), teSamples, "TeluguAnalyzer(excl)")
        }

        val neSamples = listOf(
            "१२३ नेपालको सुन्दर हिमाल र नदीहरू राम्रा छन्",
            "विद्यार्थीहरूले विद्यालयमा किताबहरू पढ्दैछन्",
            "",
        )
        LuceneNepaliAnalyzer().use { lNe ->
            assertMatchesAll(lNe, NepaliAnalyzer(), neSamples, "NepaliAnalyzer")
        }
        LuceneNepaliAnalyzer(
            LuceneNepaliAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("नदीहरू"), false),
        ).use { lNeExcl ->
            assertMatchesAll(lNeExcl, NepaliAnalyzer(stemExclusions = setOf("नदीहरू")), neSamples, "NepaliAnalyzer(excl)")
        }

        val ckbSamples = listOf(
            "كتێبەكان و قوتابخانە گەورەكان لە كوردستان ١٢٣",
            "رۆژنامەكانمان لە شارەكاندا دەخوێندرێنەوە هەورەها",
            "",
        )
        LuceneSoraniAnalyzer().use { lCkb ->
            assertMatchesAll(lCkb, SoraniAnalyzer(), ckbSamples, "SoraniAnalyzer")
        }
        LuceneSoraniAnalyzer(
            LuceneSoraniAnalyzer.getDefaultStopSet(),
            CharArraySet(listOf("گەورەكان"), false),
        ).use { lCkbExcl ->
            assertMatchesAll(lCkbExcl, SoraniAnalyzer(stemExclusions = setOf("گەورەكان")), ckbSamples, "SoraniAnalyzer(excl)")
        }
    }

    private fun assertStopSetMatches(
        luceneSet: CharArraySet,
        kuceneSet: Set<String>,
        label: String,
    ) {
        val expected = luceneSet.mapTo(HashSet()) { item ->
            when (item) {
                is CharArray -> item.concatToString()
                else -> item.toString()
            }
        }
        assertEquals(expected, kuceneSet, "$label stop word set mismatch")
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
