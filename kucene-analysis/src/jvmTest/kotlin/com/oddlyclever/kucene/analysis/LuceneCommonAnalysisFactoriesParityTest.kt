package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharFilterFactory as LuceneCharFilterFactory
import org.apache.lucene.analysis.TokenFilterFactory as LuceneTokenFilterFactory
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.TokenizerFactory as LuceneTokenizerFactory
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneCommonAnalysisFactoriesParityTest {

    private fun collectTerms(ts: TokenStream): List<String> {
        val termAttr = ts.addAttribute(CharTermAttribute::class.java)
        val out = ArrayList<String>()
        ts.reset()
        while (ts.incrementToken()) {
            out.add(termAttr.toString())
        }
        ts.end()
        ts.close()
        return out
    }

    @Test
    fun all133FactoryNamesMatchLucene106() {
        val pairs = listOf(
            org.apache.lucene.analysis.ar.ArabicNormalizationFilterFactory.NAME to ArabicNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.ar.ArabicStemFilterFactory.NAME to ArabicStemFilterFactory.NAME,
            org.apache.lucene.analysis.bg.BulgarianStemFilterFactory.NAME to BulgarianStemFilterFactory.NAME,
            org.apache.lucene.analysis.bn.BengaliNormalizationFilterFactory.NAME to BengaliNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.bn.BengaliStemFilterFactory.NAME to BengaliStemFilterFactory.NAME,
            org.apache.lucene.analysis.boost.DelimitedBoostTokenFilterFactory.NAME to DelimitedBoostTokenFilterFactory.NAME,
            org.apache.lucene.analysis.br.BrazilianStemFilterFactory.NAME to BrazilianStemFilterFactory.NAME,
            org.apache.lucene.analysis.charfilter.HTMLStripCharFilterFactory.NAME to HTMLStripCharFilterFactory.NAME,
            org.apache.lucene.analysis.charfilter.MappingCharFilterFactory.NAME to MappingCharFilterFactory.NAME,
            org.apache.lucene.analysis.cjk.CJKBigramFilterFactory.NAME to CJKBigramFilterFactory.NAME,
            org.apache.lucene.analysis.cjk.CJKWidthCharFilterFactory.NAME to CJKWidthCharFilterFactory.NAME,
            org.apache.lucene.analysis.cjk.CJKWidthFilterFactory.NAME to CJKWidthFilterFactory.NAME,
            org.apache.lucene.analysis.ckb.SoraniNormalizationFilterFactory.NAME to SoraniNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.ckb.SoraniStemFilterFactory.NAME to SoraniStemFilterFactory.NAME,
            org.apache.lucene.analysis.classic.ClassicFilterFactory.NAME to ClassicFilterFactory.NAME,
            org.apache.lucene.analysis.classic.ClassicTokenizerFactory.NAME to ClassicTokenizerFactory.NAME,
            org.apache.lucene.analysis.commongrams.CommonGramsFilterFactory.NAME to CommonGramsFilterFactory.NAME,
            org.apache.lucene.analysis.commongrams.CommonGramsQueryFilterFactory.NAME to CommonGramsQueryFilterFactory.NAME,
            org.apache.lucene.analysis.compound.DictionaryCompoundWordTokenFilterFactory.NAME to DictionaryCompoundWordTokenFilterFactory.NAME,
            org.apache.lucene.analysis.compound.HyphenationCompoundWordTokenFilterFactory.NAME to HyphenationCompoundWordTokenFilterFactory.NAME,
            org.apache.lucene.analysis.core.CaseFoldingFilterFactory.NAME to CaseFoldingFilterFactory.NAME,
            org.apache.lucene.analysis.core.DecimalDigitFilterFactory.NAME to DecimalDigitFilterFactory.NAME,
            org.apache.lucene.analysis.core.FlattenGraphFilterFactory.NAME to FlattenGraphFilterFactory.NAME,
            org.apache.lucene.analysis.core.KeywordTokenizerFactory.NAME to KeywordTokenizerFactory.NAME,
            org.apache.lucene.analysis.core.LetterTokenizerFactory.NAME to LetterTokenizerFactory.NAME,
            org.apache.lucene.analysis.core.LowerCaseFilterFactory.NAME to LowerCaseFilterFactory.NAME,
            org.apache.lucene.analysis.core.StopFilterFactory.NAME to StopFilterFactory.NAME,
            org.apache.lucene.analysis.core.TypeTokenFilterFactory.NAME to TypeTokenFilterFactory.NAME,
            org.apache.lucene.analysis.core.UpperCaseFilterFactory.NAME to UpperCaseFilterFactory.NAME,
            org.apache.lucene.analysis.core.WhitespaceTokenizerFactory.NAME to WhitespaceTokenizerFactory.NAME,
            org.apache.lucene.analysis.cz.CzechStemFilterFactory.NAME to CzechStemFilterFactory.NAME,
            org.apache.lucene.analysis.de.GermanLightStemFilterFactory.NAME to GermanLightStemFilterFactory.NAME,
            org.apache.lucene.analysis.de.GermanMinimalStemFilterFactory.NAME to GermanMinimalStemFilterFactory.NAME,
            org.apache.lucene.analysis.de.GermanNormalizationFilterFactory.NAME to GermanNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.de.GermanStemFilterFactory.NAME to GermanStemFilterFactory.NAME,
            org.apache.lucene.analysis.el.GreekLowerCaseFilterFactory.NAME to GreekLowerCaseFilterFactory.NAME,
            org.apache.lucene.analysis.el.GreekStemFilterFactory.NAME to GreekStemFilterFactory.NAME,
            org.apache.lucene.analysis.email.UAX29URLEmailTokenizerFactory.NAME to UAX29URLEmailTokenizerFactory.NAME,
            org.apache.lucene.analysis.en.EnglishMinimalStemFilterFactory.NAME to EnglishMinimalStemFilterFactory.NAME,
            org.apache.lucene.analysis.en.EnglishPossessiveFilterFactory.NAME to EnglishPossessiveFilterFactory.NAME,
            org.apache.lucene.analysis.en.KStemFilterFactory.NAME to KStemFilterFactory.NAME,
            org.apache.lucene.analysis.en.PorterStemFilterFactory.NAME to PorterStemFilterFactory.NAME,
            org.apache.lucene.analysis.es.SpanishLightStemFilterFactory.NAME to SpanishLightStemFilterFactory.NAME,
            org.apache.lucene.analysis.es.SpanishMinimalStemFilterFactory.NAME to SpanishMinimalStemFilterFactory.NAME,
            org.apache.lucene.analysis.es.SpanishPluralStemFilterFactory.NAME to SpanishPluralStemFilterFactory.NAME,
            org.apache.lucene.analysis.fa.PersianCharFilterFactory.NAME to PersianCharFilterFactory.NAME,
            org.apache.lucene.analysis.fa.PersianNormalizationFilterFactory.NAME to PersianNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.fa.PersianStemFilterFactory.NAME to PersianStemFilterFactory.NAME,
            org.apache.lucene.analysis.fi.FinnishLightStemFilterFactory.NAME to FinnishLightStemFilterFactory.NAME,
            org.apache.lucene.analysis.fr.FrenchLightStemFilterFactory.NAME to FrenchLightStemFilterFactory.NAME,
            org.apache.lucene.analysis.fr.FrenchMinimalStemFilterFactory.NAME to FrenchMinimalStemFilterFactory.NAME,
            org.apache.lucene.analysis.ga.IrishLowerCaseFilterFactory.NAME to IrishLowerCaseFilterFactory.NAME,
            org.apache.lucene.analysis.gl.GalicianMinimalStemFilterFactory.NAME to GalicianMinimalStemFilterFactory.NAME,
            org.apache.lucene.analysis.gl.GalicianStemFilterFactory.NAME to GalicianStemFilterFactory.NAME,
            org.apache.lucene.analysis.hi.HindiNormalizationFilterFactory.NAME to HindiNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.hi.HindiStemFilterFactory.NAME to HindiStemFilterFactory.NAME,
            org.apache.lucene.analysis.hu.HungarianLightStemFilterFactory.NAME to HungarianLightStemFilterFactory.NAME,
            org.apache.lucene.analysis.id.IndonesianStemFilterFactory.NAME to IndonesianStemFilterFactory.NAME,
            org.apache.lucene.analysis.`in`.IndicNormalizationFilterFactory.NAME to IndicNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.it.ItalianLightStemFilterFactory.NAME to ItalianLightStemFilterFactory.NAME,
            org.apache.lucene.analysis.lv.LatvianStemFilterFactory.NAME to LatvianStemFilterFactory.NAME,
            org.apache.lucene.analysis.minhash.MinHashFilterFactory.NAME to MinHashFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.ASCIIFoldingFilterFactory.NAME to ASCIIFoldingFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.CapitalizationFilterFactory.NAME to CapitalizationFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.CodepointCountFilterFactory.NAME to CodepointCountFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.ConcatenateGraphFilterFactory.NAME to ConcatenateGraphFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.ConditionalTokenFilterFactory.NAME to ConditionalTokenFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.DateRecognizerFilterFactory.NAME to DateRecognizerFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.DelimitedTermFrequencyTokenFilterFactory.NAME to DelimitedTermFrequencyTokenFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.DropIfFlaggedFilterFactory.NAME to DropIfFlaggedFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.FingerprintFilterFactory.NAME to FingerprintFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.FixBrokenOffsetsFilterFactory.NAME to FixBrokenOffsetsFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.HyphenatedWordsFilterFactory.NAME to HyphenatedWordsFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.KeepWordFilterFactory.NAME to KeepWordFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.KeywordMarkerFilterFactory.NAME to KeywordMarkerFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.KeywordRepeatFilterFactory.NAME to KeywordRepeatFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.LengthFilterFactory.NAME to LengthFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.LimitTokenCountFilterFactory.NAME to LimitTokenCountFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.LimitTokenOffsetFilterFactory.NAME to LimitTokenOffsetFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.LimitTokenPositionFilterFactory.NAME to LimitTokenPositionFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.ProtectedTermFilterFactory.NAME to ProtectedTermFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.RemoveDuplicatesTokenFilterFactory.NAME to RemoveDuplicatesTokenFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.ScandinavianFoldingFilterFactory.NAME to ScandinavianFoldingFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.ScandinavianNormalizationFilterFactory.NAME to ScandinavianNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.StemmerOverrideFilterFactory.NAME to StemmerOverrideFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.TrimFilterFactory.NAME to TrimFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.TruncateTokenFilterFactory.NAME to TruncateTokenFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.TypeAsSynonymFilterFactory.NAME to TypeAsSynonymFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.WordDelimiterFilterFactory.NAME to WordDelimiterFilterFactory.NAME,
            org.apache.lucene.analysis.miscellaneous.WordDelimiterGraphFilterFactory.NAME to WordDelimiterGraphFilterFactory.NAME,
            org.apache.lucene.analysis.ngram.EdgeNGramFilterFactory.NAME to EdgeNGramFilterFactory.NAME,
            org.apache.lucene.analysis.ngram.EdgeNGramTokenizerFactory.NAME to EdgeNGramTokenizerFactory.NAME,
            org.apache.lucene.analysis.ngram.NGramFilterFactory.NAME to NGramFilterFactory.NAME,
            org.apache.lucene.analysis.ngram.NGramTokenizerFactory.NAME to NGramTokenizerFactory.NAME,
            org.apache.lucene.analysis.no.NorwegianLightStemFilterFactory.NAME to NorwegianLightStemFilterFactory.NAME,
            org.apache.lucene.analysis.no.NorwegianMinimalStemFilterFactory.NAME to NorwegianMinimalStemFilterFactory.NAME,
            org.apache.lucene.analysis.no.NorwegianNormalizationFilterFactory.NAME to NorwegianNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.path.PathHierarchyTokenizerFactory.NAME to PathHierarchyTokenizerFactory.NAME,
            org.apache.lucene.analysis.pattern.PatternCaptureGroupFilterFactory.NAME to PatternCaptureGroupFilterFactory.NAME,
            org.apache.lucene.analysis.pattern.PatternReplaceCharFilterFactory.NAME to PatternReplaceCharFilterFactory.NAME,
            org.apache.lucene.analysis.pattern.PatternReplaceFilterFactory.NAME to PatternReplaceFilterFactory.NAME,
            org.apache.lucene.analysis.pattern.PatternTokenizerFactory.NAME to PatternTokenizerFactory.NAME,
            org.apache.lucene.analysis.pattern.PatternTypingFilterFactory.NAME to PatternTypingFilterFactory.NAME,
            org.apache.lucene.analysis.pattern.SimplePatternSplitTokenizerFactory.NAME to SimplePatternSplitTokenizerFactory.NAME,
            org.apache.lucene.analysis.pattern.SimplePatternTokenizerFactory.NAME to SimplePatternTokenizerFactory.NAME,
            org.apache.lucene.analysis.payloads.DelimitedPayloadTokenFilterFactory.NAME to DelimitedPayloadTokenFilterFactory.NAME,
            org.apache.lucene.analysis.payloads.NumericPayloadTokenFilterFactory.NAME to NumericPayloadTokenFilterFactory.NAME,
            org.apache.lucene.analysis.payloads.TokenOffsetPayloadTokenFilterFactory.NAME to TokenOffsetPayloadTokenFilterFactory.NAME,
            org.apache.lucene.analysis.payloads.TypeAsPayloadTokenFilterFactory.NAME to TypeAsPayloadTokenFilterFactory.NAME,
            org.apache.lucene.analysis.pt.PortugueseLightStemFilterFactory.NAME to PortugueseLightStemFilterFactory.NAME,
            org.apache.lucene.analysis.pt.PortugueseMinimalStemFilterFactory.NAME to PortugueseMinimalStemFilterFactory.NAME,
            org.apache.lucene.analysis.pt.PortugueseStemFilterFactory.NAME to PortugueseStemFilterFactory.NAME,
            org.apache.lucene.analysis.reverse.ReverseStringFilterFactory.NAME to ReverseStringFilterFactory.NAME,
            org.apache.lucene.analysis.ro.RomanianNormalizationFilterFactory.NAME to RomanianNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.ru.RussianLightStemFilterFactory.NAME to RussianLightStemFilterFactory.NAME,
            org.apache.lucene.analysis.shingle.FixedShingleFilterFactory.NAME to FixedShingleFilterFactory.NAME,
            org.apache.lucene.analysis.shingle.ShingleFilterFactory.NAME to ShingleFilterFactory.NAME,
            org.apache.lucene.analysis.sr.SerbianNormalizationFilterFactory.NAME to SerbianNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.sv.SwedishLightStemFilterFactory.NAME to SwedishLightStemFilterFactory.NAME,
            org.apache.lucene.analysis.sv.SwedishMinimalStemFilterFactory.NAME to SwedishMinimalStemFilterFactory.NAME,
            org.apache.lucene.analysis.synonym.SynonymFilterFactory.NAME to SynonymFilterFactory.NAME,
            org.apache.lucene.analysis.synonym.SynonymGraphFilterFactory.NAME to SynonymGraphFilterFactory.NAME,
            org.apache.lucene.analysis.synonym.word2vec.Word2VecSynonymFilterFactory.NAME to Word2VecSynonymFilterFactory.NAME,
            org.apache.lucene.analysis.te.TeluguNormalizationFilterFactory.NAME to TeluguNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.te.TeluguStemFilterFactory.NAME to TeluguStemFilterFactory.NAME,
            org.apache.lucene.analysis.th.ThaiCharFilterFactory.NAME to ThaiCharFilterFactory.NAME,
            org.apache.lucene.analysis.th.ThaiNormalizationFilterFactory.NAME to ThaiNormalizationFilterFactory.NAME,
            org.apache.lucene.analysis.th.ThaiRepeatFilterFactory.NAME to ThaiRepeatFilterFactory.NAME,
            org.apache.lucene.analysis.th.ThaiTokenizerFactory.NAME to ThaiTokenizerFactory.NAME,
            org.apache.lucene.analysis.tr.ApostropheFilterFactory.NAME to ApostropheFilterFactory.NAME,
            org.apache.lucene.analysis.tr.TurkishLowerCaseFilterFactory.NAME to TurkishLowerCaseFilterFactory.NAME,
            org.apache.lucene.analysis.util.ElisionFilterFactory.NAME to ElisionFilterFactory.NAME,
            org.apache.lucene.analysis.wikipedia.WikipediaTokenizerFactory.NAME to WikipediaTokenizerFactory.NAME,
        )
        assertEquals(133, pairs.size)
        for ((expected, actual) in pairs) {
            assertEquals(expected, actual)
        }
    }

    @Test
    fun factoryOutputsAndHelpersMatchLucene106() {
        fun checkFilterParity(
            text: String,
            lFactory: LuceneTokenFilterFactory,
            kFactory: TokenFilterFactory,
        ) {
            val lWs = LuceneWhitespaceTokenizer().apply { setReader(StringReader(text)) }
            val expected = collectTerms(lFactory.create(lWs))
            val actual = kFactory.create().filter(WhitespaceAnalyzer.tokenize("f", text)).map { it.term }
            assertEquals(expected, actual, "Filter parity mismatch for ${kFactory::class.simpleName} on '$text'")
        }

        fun checkTokenizerParity(
            text: String,
            lFactory: LuceneTokenizerFactory,
            kFactory: TokenizerFactory,
        ) {
            val expected = collectTerms(lFactory.create().apply { setReader(StringReader(text)) })
            val actual = kFactory.create().tokenize("f", text).map { it.term }
            assertEquals(expected, actual, "Tokenizer parity mismatch for ${kFactory::class.simpleName} on '$text'")
        }

        fun checkCharFilterParity(
            text: String,
            lFactory: LuceneCharFilterFactory,
            kFactory: CharFilterFactory,
        ) {
            val expected = lFactory.create(StringReader(text)).readText()
            val actual = kFactory.create().filter(text).text
            assertEquals(expected, actual, "CharFilter parity mismatch for ${kFactory::class.simpleName}")
        }

        // TokenFilters
        checkFilterParity(
            "Café ALPHA beta",
            org.apache.lucene.analysis.core.LowerCaseFilterFactory(mutableMapOf()),
            LowerCaseFilterFactory(),
        )
        checkFilterParity(
            "Café alpha beta",
            org.apache.lucene.analysis.core.UpperCaseFilterFactory(mutableMapOf()),
            UpperCaseFilterFactory(),
        )
        checkFilterParity(
            "Café résumé naïve",
            org.apache.lucene.analysis.miscellaneous.ASCIIFoldingFilterFactory(mutableMapOf("preserveOriginal" to "true")),
            ASCIIFoldingFilterFactory(mapOf("preserveOriginal" to "true")),
        )
        checkFilterParity(
            "a to cat zebra elephant",
            org.apache.lucene.analysis.miscellaneous.LengthFilterFactory(mutableMapOf("min" to "2", "max" to "5")),
            LengthFilterFactory(mapOf("min" to "2", "max" to "5")),
        )
        checkFilterParity(
            "alpha beta gamma",
            org.apache.lucene.analysis.reverse.ReverseStringFilterFactory(mutableMapOf()),
            ReverseStringFilterFactory(),
        )
        checkFilterParity(
            "one two three",
            org.apache.lucene.analysis.shingle.ShingleFilterFactory(mutableMapOf("minShingleSize" to "2", "maxShingleSize" to "2", "outputUnigrams" to "true")),
            ShingleFilterFactory(mapOf("minShingleSize" to "2", "maxShingleSize" to "2", "outputUnigrams" to "true")),
        )
        checkFilterParity(
            "search",
            org.apache.lucene.analysis.ngram.NGramFilterFactory(mutableMapOf("minGramSize" to "2", "maxGramSize" to "3")),
            NGramFilterFactory(mapOf("minGramSize" to "2", "maxGramSize" to "3")),
        )
        checkFilterParity(
            "search",
            org.apache.lucene.analysis.ngram.EdgeNGramFilterFactory(mutableMapOf("minGramSize" to "1", "maxGramSize" to "4")),
            EdgeNGramFilterFactory(mapOf("minGramSize" to "1", "maxGramSize" to "4")),
        )
        checkFilterParity(
            "foo123bar foo",
            org.apache.lucene.analysis.pattern.PatternReplaceFilterFactory(mutableMapOf("pattern" to "\\d+", "replacement" to "#", "replace" to "all")),
            PatternReplaceFilterFactory(mapOf("pattern" to "\\d+", "replacement" to "#", "replace" to "all")),
        )
        checkFilterParity(
            "WiFi-123 CamelCase",
            org.apache.lucene.analysis.miscellaneous.WordDelimiterFilterFactory(mutableMapOf()),
            WordDelimiterFilterFactory(),
        )
        checkFilterParity(
            "WiFi-123 CamelCase",
            org.apache.lucene.analysis.miscellaneous.WordDelimiterGraphFilterFactory(mutableMapOf()),
            WordDelimiterGraphFilterFactory(),
        )
        checkFilterParity(
            "hello world",
            org.apache.lucene.analysis.miscellaneous.CapitalizationFilterFactory(mutableMapOf("onlyFirstWord" to "false")),
            CapitalizationFilterFactory(mapOf("onlyFirstWord" to "false")),
        )
        checkFilterParity(
            "häuser gärten bären",
            org.apache.lucene.analysis.de.GermanLightStemFilterFactory(mutableMapOf()),
            GermanLightStemFilterFactory(),
        )
        checkFilterParity(
            "cheval animaux journaux",
            org.apache.lucene.analysis.fr.FrenchLightStemFilterFactory(mutableMapOf()),
            FrenchLightStemFilterFactory(),
        )
        checkFilterParity(
            "hablando corriendo felicidad",
            org.apache.lucene.analysis.es.SpanishLightStemFilterFactory(mutableMapOf()),
            SpanishLightStemFilterFactory(),
        )
        checkFilterParity(
            "flores cidades homens",
            org.apache.lucene.analysis.pt.PortugueseLightStemFilterFactory(mutableMapOf()),
            PortugueseLightStemFilterFactory(),
        )
        checkFilterParity(
            "İSTANBUL DİYARBAKIR",
            org.apache.lucene.analysis.tr.TurkishLowerCaseFilterFactory(mutableMapOf()),
            TurkishLowerCaseFilterFactory(),
        )
        checkFilterParity(
            "الكتاب المدرسة",
            org.apache.lucene.analysis.ar.ArabicNormalizationFilterFactory(mutableMapOf()),
            ArabicNormalizationFilterFactory(),
        )

        // Tokenizers
        checkTokenizerParity(
            "hello\u00A0world foo_bar",
            org.apache.lucene.analysis.core.WhitespaceTokenizerFactory(mutableMapOf("rule" to "unicode")),
            WhitespaceTokenizerFactory(mapOf("rule" to "unicode")),
        )
        checkTokenizerParity(
            "hello world 123!",
            org.apache.lucene.analysis.core.WhitespaceTokenizerFactory(mutableMapOf("rule" to "java")),
            WhitespaceTokenizerFactory(mapOf("rule" to "java")),
        )
        checkTokenizerParity(
            "U.S.A. O'Reilly's AT&T",
            org.apache.lucene.analysis.classic.ClassicTokenizerFactory(mutableMapOf()),
            ClassicTokenizerFactory(),
        )
        checkTokenizerParity(
            "abc123def!",
            org.apache.lucene.analysis.core.LetterTokenizerFactory(mutableMapOf()),
            LetterTokenizerFactory(),
        )
        checkTokenizerParity(
            "/a/b/c",
            org.apache.lucene.analysis.path.PathHierarchyTokenizerFactory(mutableMapOf("delimiter" to "/")),
            PathHierarchyTokenizerFactory(mapOf("delimiter" to "/")),
        )
        checkTokenizerParity(
            "kucene",
            org.apache.lucene.analysis.ngram.NGramTokenizerFactory(mutableMapOf("minGramSize" to "2", "maxGramSize" to "3")),
            NGramTokenizerFactory(mapOf("minGramSize" to "2", "maxGramSize" to "3")),
        )
        checkTokenizerParity(
            "kucene",
            org.apache.lucene.analysis.ngram.EdgeNGramTokenizerFactory(mutableMapOf("minGramSize" to "1", "maxGramSize" to "4")),
            EdgeNGramTokenizerFactory(mapOf("minGramSize" to "1", "maxGramSize" to "4")),
        )

        // CharFilters
        checkCharFilterParity(
            "<p>Hello &amp; <b>world</b></p>",
            org.apache.lucene.analysis.charfilter.HTMLStripCharFilterFactory(mutableMapOf()),
            HTMLStripCharFilterFactory(),
        )
        checkCharFilterParity(
            "foo 123 bar 456",
            org.apache.lucene.analysis.pattern.PatternReplaceCharFilterFactory(mutableMapOf("pattern" to "\\d+", "replacement" to "NUM")),
            PatternReplaceCharFilterFactory(mapOf("pattern" to "\\d+", "replacement" to "NUM")),
        )
    }
}
