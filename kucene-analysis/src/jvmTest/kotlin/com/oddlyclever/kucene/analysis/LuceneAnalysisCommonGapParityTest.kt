package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.compound.hyphenation.TernaryTree as KuceneTernaryTree
import com.oddlyclever.kucene.store.automaton.FiniteStringsIterator as KuceneFiniteStringsIterator
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.CharFilterFactory as LuceneCharFilterFactory
import org.apache.lucene.analysis.FilteringTokenFilter as LuceneFilteringTokenFilter
import org.apache.lucene.analysis.StopFilter as LuceneStopFilter
import org.apache.lucene.analysis.TokenFilterFactory as LuceneTokenFilterFactory
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.TokenizerFactory as LuceneTokenizerFactory
import org.apache.lucene.analysis.standard.StandardTokenizerFactory as LuceneStandardTokenizerFactory
import org.apache.lucene.analysis.ar.ArabicAnalyzer as LuceneArabicAnalyzer
import org.apache.lucene.analysis.ar.ArabicNormalizationFilterFactory as LuceneArabicNormFactory
import org.apache.lucene.analysis.bg.BulgarianAnalyzer as LuceneBulgarianAnalyzer
import org.apache.lucene.analysis.bn.BengaliAnalyzer as LuceneBengaliAnalyzer
import org.apache.lucene.analysis.bn.BengaliNormalizationFilterFactory as LuceneBengaliNormFactory
import org.apache.lucene.analysis.br.BrazilianAnalyzer as LuceneBrazilianAnalyzer
import org.apache.lucene.analysis.ca.CatalanAnalyzer as LuceneCatalanAnalyzer
import org.apache.lucene.analysis.charfilter.MappingCharFilterFactory as LuceneMappingCharFactory
import org.apache.lucene.analysis.cjk.CJKAnalyzer as LuceneCJKAnalyzer
import org.apache.lucene.analysis.cjk.CJKWidthCharFilterFactory as LuceneCJKWidthCharFactory
import org.apache.lucene.analysis.cjk.CJKWidthFilterFactory as LuceneCJKWidthFactory
import org.apache.lucene.analysis.ckb.SoraniAnalyzer as LuceneSoraniAnalyzer
import org.apache.lucene.analysis.ckb.SoraniNormalizationFilterFactory as LuceneSoraniNormFactory
import org.apache.lucene.analysis.commongrams.CommonGramsFilter as LuceneCommonGramsFilter
import org.apache.lucene.analysis.commongrams.CommonGramsQueryFilter as LuceneCommonGramsQueryFilter
import org.apache.lucene.analysis.compound.hyphenation.HyphenationTree as LuceneHyphenationTree
import org.apache.lucene.analysis.core.CaseFoldingFilterFactory as LuceneCaseFoldingFactory
import org.apache.lucene.analysis.core.DecimalDigitFilterFactory as LuceneDecimalDigitFactory
import org.apache.lucene.analysis.core.FlattenGraphFilter as LuceneFlattenGraphFilter
import org.apache.lucene.analysis.core.KeywordTokenizer
import org.apache.lucene.analysis.core.LowerCaseFilterFactory as LuceneLowerCaseFactory
import org.apache.lucene.analysis.core.UpperCaseFilterFactory as LuceneUpperCaseFactory
import org.apache.lucene.analysis.custom.CustomAnalyzer as LuceneCustomAnalyzer
import org.apache.lucene.analysis.cz.CzechAnalyzer as LuceneCzechAnalyzer
import org.apache.lucene.analysis.da.DanishAnalyzer as LuceneDanishAnalyzer
import org.apache.lucene.analysis.de.GermanAnalyzer as LuceneGermanAnalyzer
import org.apache.lucene.analysis.de.GermanNormalizationFilterFactory as LuceneGermanNormFactory
import org.apache.lucene.analysis.el.GreekAnalyzer as LuceneGreekAnalyzer
import org.apache.lucene.analysis.el.GreekLowerCaseFilterFactory as LuceneGreekLowerFactory
import org.apache.lucene.analysis.en.EnglishAnalyzer as LuceneEnglishAnalyzer
import org.apache.lucene.analysis.es.SpanishAnalyzer as LuceneSpanishAnalyzer
import org.apache.lucene.analysis.et.EstonianAnalyzer as LuceneEstonianAnalyzer
import org.apache.lucene.analysis.eu.BasqueAnalyzer as LuceneBasqueAnalyzer
import org.apache.lucene.analysis.fa.PersianAnalyzer as LucenePersianAnalyzer
import org.apache.lucene.analysis.fa.PersianCharFilterFactory as LucenePersianCharFactory
import org.apache.lucene.analysis.fa.PersianNormalizationFilterFactory as LucenePersianNormFactory
import org.apache.lucene.analysis.fi.FinnishAnalyzer as LuceneFinnishAnalyzer
import org.apache.lucene.analysis.fr.FrenchAnalyzer as LuceneFrenchAnalyzer
import org.apache.lucene.analysis.ga.IrishAnalyzer as LuceneIrishAnalyzer
import org.apache.lucene.analysis.ga.IrishLowerCaseFilterFactory as LuceneIrishLowerFactory
import org.apache.lucene.analysis.gl.GalicianAnalyzer as LuceneGalicianAnalyzer
import org.apache.lucene.analysis.hi.HindiAnalyzer as LuceneHindiAnalyzer
import org.apache.lucene.analysis.hi.HindiNormalizationFilterFactory as LuceneHindiNormFactory
import org.apache.lucene.analysis.hu.HungarianAnalyzer as LuceneHungarianAnalyzer
import org.apache.lucene.analysis.hy.ArmenianAnalyzer as LuceneArmenianAnalyzer
import org.apache.lucene.analysis.id.IndonesianAnalyzer as LuceneIndonesianAnalyzer
import org.apache.lucene.analysis.`in`.IndicNormalizationFilterFactory as LuceneIndicNormFactory
import org.apache.lucene.analysis.it.ItalianAnalyzer as LuceneItalianAnalyzer
import org.apache.lucene.analysis.lt.LithuanianAnalyzer as LuceneLithuanianAnalyzer
import org.apache.lucene.analysis.lv.LatvianAnalyzer as LuceneLatvianAnalyzer
import org.apache.lucene.analysis.miscellaneous.ASCIIFoldingFilter as LuceneASCIIFoldingFilter
import org.apache.lucene.analysis.miscellaneous.ASCIIFoldingFilterFactory as LuceneASCIIFoldingFactory
import org.apache.lucene.analysis.miscellaneous.CodepointCountFilter as LuceneCodepointCountFilter
import org.apache.lucene.analysis.miscellaneous.ConcatenateGraphFilter as LuceneConcatenateGraphFilter
import org.apache.lucene.analysis.miscellaneous.KeepWordFilter as LuceneKeepWordFilter
import org.apache.lucene.analysis.miscellaneous.LengthFilter as LuceneLengthFilter
import org.apache.lucene.analysis.miscellaneous.ScandinavianFoldingFilterFactory as LuceneScandFoldingFactory
import org.apache.lucene.analysis.miscellaneous.ScandinavianNormalizationFilterFactory as LuceneScandNormFactory
import org.apache.lucene.analysis.miscellaneous.StemmerOverrideFilter as LuceneStemmerOverrideFilter
import org.apache.lucene.analysis.miscellaneous.TrimFilterFactory as LuceneTrimFactory
import org.apache.lucene.analysis.miscellaneous.WordDelimiterGraphFilter as LuceneWordDelimiterGraphFilter
import org.apache.lucene.analysis.ne.NepaliAnalyzer as LuceneNepaliAnalyzer
import org.apache.lucene.analysis.nl.DutchAnalyzer as LuceneDutchAnalyzer
import org.apache.lucene.analysis.no.NorwegianAnalyzer as LuceneNorwegianAnalyzer
import org.apache.lucene.analysis.no.NorwegianNormalizationFilterFactory as LuceneNorwegianNormFactory
import org.apache.lucene.analysis.pattern.PatternReplaceCharFilterFactory as LucenePatternReplaceCharFactory
import org.apache.lucene.analysis.pt.PortugueseAnalyzer as LucenePortugueseAnalyzer
import org.apache.lucene.analysis.ro.RomanianAnalyzer as LuceneRomanianAnalyzer
import org.apache.lucene.analysis.ro.RomanianNormalizationFilterFactory as LuceneRomanianNormFactory
import org.apache.lucene.analysis.ru.RussianAnalyzer as LuceneRussianAnalyzer
import org.apache.lucene.analysis.sr.SerbianAnalyzer as LuceneSerbianAnalyzer
import org.apache.lucene.analysis.sr.SerbianNormalizationFilterFactory as LuceneSerbianNormFactory
import org.apache.lucene.analysis.sv.SwedishAnalyzer as LuceneSwedishAnalyzer
import org.apache.lucene.analysis.synonym.SolrSynonymParser as LuceneSolrSynonymParser
import org.apache.lucene.analysis.ta.TamilAnalyzer as LuceneTamilAnalyzer
import org.apache.lucene.analysis.te.TeluguAnalyzer as LuceneTeluguAnalyzer
import org.apache.lucene.analysis.te.TeluguNormalizationFilterFactory as LuceneTeluguNormFactory
import org.apache.lucene.analysis.th.ThaiAnalyzer as LuceneThaiAnalyzer
import org.apache.lucene.analysis.th.ThaiCharFilterFactory as LuceneThaiCharFactory
import org.apache.lucene.analysis.th.ThaiNormalizationFilterFactory as LuceneThaiNormFactory
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import org.apache.lucene.analysis.tr.TurkishAnalyzer as LuceneTurkishAnalyzer
import org.apache.lucene.analysis.tr.TurkishLowerCaseFilterFactory as LuceneTurkishLowerFactory
import org.apache.lucene.analysis.util.CharArrayIterator as LuceneCharArrayIterator
import org.apache.lucene.analysis.util.ElisionFilterFactory as LuceneElisionFactory
import org.apache.lucene.util.CharsRefBuilder
import org.apache.lucene.util.ResourceLoader as LuceneResourceLoader
import org.apache.lucene.util.automaton.FiniteStringsIterator as LuceneFiniteStringsIterator
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneAnalysisCommonGapParityTest {

    private fun luceneSetToStrings(set: CharArraySet): Set<String> =
        set.mapTo(HashSet()) { (it as CharArray).concatToString() }

    private fun normalizeWithLucene(factory: LuceneCharFilterFactory, text: String): String =
        factory.normalize(StringReader(text)).readText()

    private fun normalizeWithLucene(factory: LuceneTokenFilterFactory, text: String): List<String> {
        val tok = KeywordTokenizer()
        tok.setReader(StringReader(text))
        val ts = factory.normalize(tok)
        val termAtt = ts.addAttribute(CharTermAttribute::class.java)
        val out = ArrayList<String>()
        ts.reset()
        while (ts.incrementToken()) {
            out.add(termAtt.toString())
        }
        ts.end()
        ts.close()
        return out
    }

    @Test
    fun all39LanguageAnalyzersDefaultStopSetsMatchLucene106() {
        val pairs = listOf(
            "Arabic" to (ArabicAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneArabicAnalyzer.getDefaultStopSet())),
            "Armenian" to (ArmenianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneArmenianAnalyzer.getDefaultStopSet())),
            "Basque" to (BasqueAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneBasqueAnalyzer.getDefaultStopSet())),
            "Bengali" to (BengaliAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneBengaliAnalyzer.getDefaultStopSet())),
            "Brazilian" to (BrazilianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneBrazilianAnalyzer.getDefaultStopSet())),
            "Bulgarian" to (BulgarianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneBulgarianAnalyzer.getDefaultStopSet())),
            "Catalan" to (CatalanAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneCatalanAnalyzer.getDefaultStopSet())),
            "CJK" to (CJKAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneCJKAnalyzer.getDefaultStopSet())),
            "Czech" to (CzechAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneCzechAnalyzer.getDefaultStopSet())),
            "Danish" to (DanishAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneDanishAnalyzer.getDefaultStopSet())),
            "Dutch" to (DutchAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneDutchAnalyzer.getDefaultStopSet())),
            "English" to (EnglishAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneEnglishAnalyzer.getDefaultStopSet())),
            "Estonian" to (EstonianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneEstonianAnalyzer.getDefaultStopSet())),
            "Finnish" to (FinnishAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneFinnishAnalyzer.getDefaultStopSet())),
            "French" to (FrenchAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneFrenchAnalyzer.getDefaultStopSet())),
            "Galician" to (GalicianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneGalicianAnalyzer.getDefaultStopSet())),
            "German" to (GermanAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneGermanAnalyzer.getDefaultStopSet())),
            "Greek" to (GreekAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneGreekAnalyzer.getDefaultStopSet())),
            "Hindi" to (HindiAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneHindiAnalyzer.getDefaultStopSet())),
            "Hungarian" to (HungarianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneHungarianAnalyzer.getDefaultStopSet())),
            "Indonesian" to (IndonesianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneIndonesianAnalyzer.getDefaultStopSet())),
            "Irish" to (IrishAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneIrishAnalyzer.getDefaultStopSet())),
            "Italian" to (ItalianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneItalianAnalyzer.getDefaultStopSet())),
            "Latvian" to (LatvianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneLatvianAnalyzer.getDefaultStopSet())),
            "Lithuanian" to (LithuanianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneLithuanianAnalyzer.getDefaultStopSet())),
            "Nepali" to (NepaliAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneNepaliAnalyzer.getDefaultStopSet())),
            "Norwegian" to (NorwegianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneNorwegianAnalyzer.getDefaultStopSet())),
            "Persian" to (PersianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LucenePersianAnalyzer.getDefaultStopSet())),
            "Portuguese" to (PortugueseAnalyzer.getDefaultStopSet() to luceneSetToStrings(LucenePortugueseAnalyzer.getDefaultStopSet())),
            "Romanian" to (RomanianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneRomanianAnalyzer.getDefaultStopSet())),
            "Russian" to (RussianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneRussianAnalyzer.getDefaultStopSet())),
            "Serbian" to (SerbianAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneSerbianAnalyzer.getDefaultStopSet())),
            "Sorani" to (SoraniAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneSoraniAnalyzer.getDefaultStopSet())),
            "Spanish" to (SpanishAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneSpanishAnalyzer.getDefaultStopSet())),
            "Swedish" to (SwedishAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneSwedishAnalyzer.getDefaultStopSet())),
            "Tamil" to (TamilAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneTamilAnalyzer.getDefaultStopSet())),
            "Telugu" to (TeluguAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneTeluguAnalyzer.getDefaultStopSet())),
            "Thai" to (ThaiAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneThaiAnalyzer.getDefaultStopSet())),
            "Turkish" to (TurkishAnalyzer.getDefaultStopSet() to luceneSetToStrings(LuceneTurkishAnalyzer.getDefaultStopSet())),
        )
        assertEquals(39, pairs.size)
        val diffs = ArrayList<String>()
        for ((lang, pair) in pairs) {
            val (actual, expectedRaw) = pair
            // Lucene's LatvianAnalyzer loads stopwords.txt without skipping '#' comment lines,
            // whereas Kucene's LatvianStopWords excludes header comments cleanly.
            val expected = if (lang == "Latvian") {
                expectedRaw.filterNot { it.startsWith("#") }.toSet()
            } else {
                expectedRaw
            }
            if (actual != expected) {
                val onlyInActual = actual - expected
                val onlyInExpected = expected - actual
                diffs.add("$lang: +kucene=$onlyInActual -lucene=$onlyInExpected")
            }
        }
        assertEquals(emptyList(), diffs, "Stop set mismatches across 39 analyzers")
    }

    @Test
    fun all30NormalizingFactoriesMatchLucene106() {
        val memoryLoader = object : LuceneResourceLoader {
            override fun openResource(resource: String) = when (resource) {
                "map.txt" -> "\"ä\" => \"ae\"\n".byteInputStream()
                "art.txt" -> "l\n".byteInputStream()
                else -> error("Unexpected resource: $resource")
            }

            override fun <T : Any> findClass(cname: String, expectedType: Class<T>): Class<out T> =
                error("Unsupported")
        }

        val luceneMapping = LuceneMappingCharFactory(mutableMapOf("mapping" to "map.txt")).apply { inform(memoryLoader) }
        val kuceneMapping = MappingCharFilterFactory(mapOf("mapping" to "ä=>ae"))
        assertEquals(normalizeWithLucene(luceneMapping, "käse"), kuceneMapping.normalize("käse"))

        val charPairs = listOf(
            "cjkWidthChar" to Triple(CJKWidthCharFilterFactory(), LuceneCJKWidthCharFactory(mutableMapOf()), "ｶﾀｶﾅ１２"),
            "persianChar" to Triple(PersianCharFilterFactory(), LucenePersianCharFactory(mutableMapOf()), "می\u200Cخواهم"),
            "patternReplaceChar" to Triple(
                PatternReplaceCharFilterFactory(mapOf("pattern" to "\\d+", "replacement" to "#")),
                LucenePatternReplaceCharFactory(mutableMapOf("pattern" to "\\d+", "replacement" to "#")),
                "a12b34",
            ),
            "thaiChar" to Triple(ThaiCharFilterFactory(), LuceneThaiCharFactory(mutableMapOf()), "\u0E40\u0E40\u0E01\u0E4D\u0E32"),
        )
        for ((name, triple) in charPairs) {
            assertEquals(
                normalizeWithLucene(triple.second, triple.third),
                triple.first.normalize(triple.third),
                "CharFilterFactory.normalize mismatch for $name",
            )
        }

        val luceneElision = LuceneElisionFactory(mutableMapOf("articles" to "art.txt")).apply { inform(memoryLoader) }
        val tokenPairs = listOf(
            "arabicNorm" to Triple(ArabicNormalizationFilterFactory(), LuceneArabicNormFactory(mutableMapOf()), "أحمد"),
            "bengaliNorm" to Triple(BengaliNormalizationFilterFactory(), LuceneBengaliNormFactory(mutableMapOf()), "র\u09BC"),
            "cjkWidth" to Triple(CJKWidthFilterFactory(), LuceneCJKWidthFactory(mutableMapOf()), "ｶﾀｶﾅ１２"),
            "soraniNorm" to Triple(SoraniNormalizationFilterFactory(), LuceneSoraniNormFactory(mutableMapOf()), "ي"),
            "caseFolding" to Triple(CaseFoldingFilterFactory(), LuceneCaseFoldingFactory(mutableMapOf()), "Straße"),
            "decimalDigit" to Triple(DecimalDigitFilterFactory(), LuceneDecimalDigitFactory(mutableMapOf()), "١٢٣"),
            "lowerCase" to Triple(LowerCaseFilterFactory(), LuceneLowerCaseFactory(mutableMapOf()), "AbC"),
            "upperCase" to Triple(UpperCaseFilterFactory(), LuceneUpperCaseFactory(mutableMapOf()), "AbC"),
            "germanNorm" to Triple(GermanNormalizationFilterFactory(), LuceneGermanNormFactory(mutableMapOf()), "Märchen"),
            "greekLower" to Triple(GreekLowerCaseFilterFactory(), LuceneGreekLowerFactory(mutableMapOf()), "ΣΌΦΟΣ"),
            "persianNorm" to Triple(PersianNormalizationFilterFactory(), LucenePersianNormFactory(mutableMapOf()), "ي"),
            "irishLower" to Triple(IrishLowerCaseFilterFactory(), LuceneIrishLowerFactory(mutableMapOf()), "tAthair"),
            "hindiNorm" to Triple(HindiNormalizationFilterFactory(), LuceneHindiNormFactory(mutableMapOf()), "क़"),
            "indicNorm" to Triple(IndicNormalizationFilterFactory(), LuceneIndicNormFactory(mutableMapOf()), "क़"),
            "asciiFold" to Triple(ASCIIFoldingFilterFactory(mapOf("preserveOriginal" to "true")), LuceneASCIIFoldingFactory(mutableMapOf("preserveOriginal" to "true")), "café"),
            "scandFold" to Triple(ScandinavianFoldingFilterFactory(), LuceneScandFoldingFactory(mutableMapOf()), "blåbær"),
            "scandNorm" to Triple(ScandinavianNormalizationFilterFactory(), LuceneScandNormFactory(mutableMapOf()), "aaäö"),
            "trim" to Triple(TrimFilterFactory(), LuceneTrimFactory(mutableMapOf()), "  hello  "),
            "norwegianNorm" to Triple(NorwegianNormalizationFilterFactory(), LuceneNorwegianNormFactory(mutableMapOf()), "blåbær"),
            "romanianNorm" to Triple(RomanianNormalizationFilterFactory(), LuceneRomanianNormFactory(mutableMapOf()), "șț"),
            "serbianNorm" to Triple(SerbianNormalizationFilterFactory(mapOf("haircut" to "regular")), LuceneSerbianNormFactory(mutableMapOf("haircut" to "regular")), "краљ"),
            "teluguNorm" to Triple(TeluguNormalizationFilterFactory(), LuceneTeluguNormFactory(mutableMapOf()), "అ"),
            "thaiNorm" to Triple(ThaiNormalizationFilterFactory(), LuceneThaiNormFactory(mutableMapOf()), "นํ้า"),
            "turkishLower" to Triple(TurkishLowerCaseFilterFactory(), LuceneTurkishLowerFactory(mutableMapOf()), "İSTANBUL"),
            "elision" to Triple(ElisionFilterFactory(mapOf("articles" to "l")), luceneElision, "l'ami"),
        )
        for ((name, triple) in tokenPairs) {
            val expected = normalizeWithLucene(triple.second, triple.third)
            val actual = triple.first.normalize(listOf(Token(triple.third, 0, 0, triple.third.length))).map { it.term }
            assertEquals(expected, actual, "TokenFilterFactory.normalize mismatch for $name")
        }
    }

    @Test
    fun portedMethodsAndClassesMatchLucene106() {
        // ASCIIFoldingFilter.foldToASCII
        val kIn = "café naïve ß".toCharArray()
        val kOut = CharArray(kIn.size * 4)
        val kLen = ASCIIFoldingFilter.foldToASCII(kIn, 0, kOut, 0, kIn.size)
        val lOut = CharArray(kIn.size * 4)
        val lLen = LuceneASCIIFoldingFilter.foldToASCII(kIn, 0, lOut, 0, kIn.size)
        assertEquals(lLen, kLen)
        assertEquals(String(lOut, 0, lLen), kOut.concatToString(0, kLen))

        // WordDelimiterGraphFilter.flagsToString
        val flags = WordDelimiterGraphFilter.GENERATE_WORD_PARTS or
            WordDelimiterGraphFilter.CATENATE_WORDS or
            WordDelimiterGraphFilter.PRESERVE_ORIGINAL or
            WordDelimiterGraphFilter.SPLIT_ON_CASE_CHANGE
        assertEquals(LuceneWordDelimiterGraphFilter.flagsToString(flags), WordDelimiterGraphFilter.flagsToString(flags))

        // ConcatenateGraphFilter.toAutomaton finite string sets match
        val kConcat = ConcatenateGraphFilter(preserveSep = true)
        val kAuto = kConcat.toAutomaton(listOf(Token("foo", 0, 0, 3), Token("bar", 1, 4, 7)))
        val kStrings = HashSet<String>().apply {
            val fsi = KuceneFiniteStringsIterator(kAuto)
            while (true) {
                val ints = fsi.next() ?: break
                add(ints.map { it.toChar() }.toCharArray().concatToString())
            }
        }

        val synTokStream = object : TokenStream() {
            private val termAtt = addAttribute(CharTermAttribute::class.java)
            private val posIncAtt = addAttribute(PositionIncrementAttribute::class.java)
            private val posLenAtt = addAttribute(PositionLengthAttribute::class.java)
            private val offAtt = addAttribute(OffsetAttribute::class.java)
            private var i = 0
            override fun incrementToken(): Boolean {
                clearAttributes()
                return when (i++) {
                    0 -> { termAtt.append("foo"); posIncAtt.positionIncrement = 1; posLenAtt.positionLength = 1; offAtt.setOffset(0, 3); true }
                    1 -> { termAtt.append("bar"); posIncAtt.positionIncrement = 1; posLenAtt.positionLength = 1; offAtt.setOffset(4, 7); true }
                    else -> false
                }
            }
        }
        val lAuto = LuceneConcatenateGraphFilter(synTokStream).toAutomaton()
        val lStrings = HashSet<String>().apply {
            val fsi = LuceneFiniteStringsIterator(lAuto)
            while (true) {
                val ints = fsi.next() ?: break
                add(buildString { for (j in 0 until ints.length) append(ints.ints[ints.offset + j].toChar()) })
            }
        }
        assertEquals(lStrings, kStrings)

        // CustomAnalyzer.normalize
        val lCustom = LuceneCustomAnalyzer.builder()
            .withTokenizer("standard")
            .addTokenFilter("lowercase")
            .addTokenFilter("asciiFolding", "preserveOriginal", "true")
            .build()
        val kCustom = CustomAnalyzer.builder()
            .withTokenizer("standard")
            .addTokenFilter("lowercase")
            .addTokenFilter("asciiFolding", "preserveOriginal" to "true")
            .build()
        assertEquals(lCustom.normalize("f", "Über Café").utf8ToString(), kCustom.normalize("f", "Über Café"))

        // StemmerOverrideFilter.StemmerOverrideMap
        val kMap = StemmerOverrideFilter.Builder(true).apply { add("Houses", "house") }.build()
        val lMap = LuceneStemmerOverrideFilter.Builder(true).apply { add("Houses", "house") }.build()
        val lScratch = org.apache.lucene.util.fst.FST.Arc<org.apache.lucene.util.BytesRef>()
        assertEquals(
            lMap.get("HOUSES".toCharArray(), 6, lScratch, lMap.bytesReader)?.utf8ToString(),
            kMap.get("HOUSES"),
        )

        // TernaryTree / HyphenationTree lexicographical key iteration
        val kt = KuceneTernaryTree()
        val lt = LuceneHyphenationTree()
        for ((k, v) in listOf("zebra" to 'z', "alpha" to 'a', "alpine" to 'l')) {
            kt.insert(k, v)
            lt.insert(k, v)
        }
        val kKeys = buildList {
            val it = kt.keysIterator()
            while (it.hasMoreElements()) add(it.nextElement())
        }
        val lKeys = buildList {
            val it = lt.keys()
            while (it.hasMoreElements()) add(it.nextElement())
        }
        assertEquals(lKeys, kKeys)

        // CharArrayIterator
        val lCharIt = LuceneCharArrayIterator.newWordInstance()
        val kCharIt = CharArrayIterator.newWordInstance()
        val sample = "hello".toCharArray()
        lCharIt.setText(sample, 0, sample.size)
        kCharIt.setText(sample, 0, sample.size)
        assertEquals(lCharIt.first(), kCharIt.first())
        assertEquals(lCharIt.next(), kCharIt.next())
        assertEquals(lCharIt.last(), kCharIt.last())

        // SynonymMap.Parser.analyze
        val lSynParser = LuceneSolrSynonymParser(true, true, LuceneEnglishAnalyzer())
        val kSynParser = SynonymMap.SolrSynonymParser(true, true, EnglishAnalyzer())
        val charsRef = CharsRefBuilder()
        val lAnalyzed = lSynParser.analyze("running dogs", charsRef).toString().split(SynonymMap.WORD_SEPARATOR)
        val kAnalyzed = kSynParser.analyze("running dogs")
        assertEquals(lAnalyzed, kAnalyzed)

        // Length / CodepointCount / KeepWord FilteringTokenFilter.accept behavior
        assertEquals(listOf("cat"), LengthFilter(2, 4).filter(listOf(Token("a", 0, 0, 1), Token("cat", 1, 2, 5))).map { it.term })
        assertEquals(listOf("cat"), CodepointCountFilter(2, 4).filter(listOf(Token("a", 0, 0, 1), Token("cat", 1, 2, 5))).map { it.term })
        assertEquals(listOf("cat"), KeepWordFilter(setOf("cat")).filter(listOf(Token("a", 0, 0, 1), Token("cat", 1, 2, 5))).map { it.term })

        // StopFilter.makeStopSet & Factory SPI parity
        val lStop = LuceneStopFilter.makeStopSet(listOf("The", "And"), true)
        val kStop = StopFilter.makeStopSet(listOf("The", "And"), true)
        assertEquals(lStop.size, kStop.size)
        assertEquals(lStop.contains("the"), kStop.contains("the"))
        assertEquals(lStop.contains("Missing"), kStop.contains("Missing"))

        val lTokFac = LuceneTokenizerFactory.forName("standard", mutableMapOf("maxTokenLength" to "12"))
        val kTokFac = TokenizerFactory.forName("standard", mapOf("maxTokenLength" to "12"))
        assertEquals(LuceneTokenizerFactory.findSPIName(LuceneStandardTokenizerFactory::class.java), TokenizerFactory.findSPIName(StandardTokenizerFactory::class))
        assertEquals(
            LuceneTokenFilterFactory.findSPIName(LuceneLowerCaseFactory::class.java).lowercase(),
            TokenFilterFactory.findSPIName(LowerCaseFilterFactory::class).lowercase(),
        )
        assertEquals(
            LuceneCharFilterFactory.findSPIName(LuceneMappingCharFactory::class.java).lowercase(),
            CharFilterFactory.findSPIName(MappingCharFilterFactory::class).lowercase(),
        )
        assertTrue(lTokFac.isExplicitLuceneMatchVersion == kTokFac.isExplicitLuceneMatchVersion())
        assertTrue("standard" in LuceneTokenizerFactory.availableTokenizers() && "standard" in TokenizerFactory.availableTokenizers())
        assertTrue("lowercase" in LuceneTokenFilterFactory.availableTokenFilters() && "lowercase" in TokenFilterFactory.availableTokenFilters())
        assertTrue("mapping" in LuceneCharFilterFactory.availableCharFilters() && "mapping" in CharFilterFactory.availableCharFilters())
    }
}

private fun java.io.Reader.readText(): String = use { reader ->
    val buf = CharArray(256)
    val sb = StringBuilder()
    while (true) {
        val n = reader.read(buf)
        if (n < 0) break
        sb.append(buf, 0, n)
    }
    sb.toString()
}
